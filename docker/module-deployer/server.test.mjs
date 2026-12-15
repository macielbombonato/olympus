// Testes do module-deployer (sem dependências npm e sem Docker daemon): `cd docker/module-deployer && node --test`
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import { createServer } from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { after, describe, test } from 'node:test';

import {
  createDeployerServer,
  DEPLOYER_KEY_HEADER,
  detectBaseUrl,
  loadConfig,
  redactSecrets,
  validateComposeContent,
  validateGitRef,
  validateGitUrl,
  validateSlug,
  verifyKey,
} from './server.mjs';

const VALID_KEY = 'deployer-key-with-sufficient-entropy-0123456789';
const SAMPLE_COMPOSE = `
services:
  billing-module:
    container_name: billing-module
    environment:
      OLYMPUS_MODULE_BASE_URL: \${OLYMPUS_MODULE_BASE_URL:-http://billing-module:8091}
    expose:
      - "8091"
`;

const servers = [];
const tmpDirs = [];
after(async () => {
  servers.forEach((s) => s.close());
  await Promise.all(tmpDirs.map((d) => fs.rm(d, { recursive: true, force: true })));
});

function freePort() {
  return new Promise((resolve) => {
    const s = createServer();
    s.listen(0, '127.0.0.1', () => {
      const { port } = s.address();
      s.close(() => resolve(port));
    });
  });
}

async function start(runner, extraEnv = {}) {
  const dataDir = await fs.mkdtemp(path.join(os.tmpdir(), 'olympus-deployer-test-'));
  tmpDirs.push(dataDir);
  const port = await freePort();
  const cfg = loadConfig({
    OLYMPUS_DEPLOYER_KEY: VALID_KEY,
    OLYMPUS_DEPLOYER_PORT: String(port),
    OLYMPUS_DEPLOYER_DATA_DIR: dataDir,
    ...extraEnv,
  });
  const server = createDeployerServer(cfg, { runner, log: () => {} });
  await new Promise((resolve) => server.listen(port, '127.0.0.1', resolve));
  servers.push(server);
  const baseUrl = `http://127.0.0.1:${port}`;
  const req = (p, init = {}) =>
    fetch(`${baseUrl}${p}`, {
      ...init,
      headers: { [DEPLOYER_KEY_HEADER]: VALID_KEY, ...(init.headers || {}) },
    });
  return { cfg, dataDir, baseUrl, req };
}

async function waitForJob(req, jobId) {
  for (let i = 0; i < 40; i++) {
    const res = await req(`/jobs/${jobId}`);
    const body = await res.json();
    if (body.status !== 'RUNNING') return body;
    await new Promise((r) => setTimeout(r, 20));
  }
  throw new Error('Job não terminou a tempo');
}

describe('loadConfig e segurança de chave', () => {
  test('recusa chave ausente, curta, placeholder ou igual à chave interna', () => {
    assert.throws(() => loadConfig({}), /OLYMPUS_DEPLOYER_KEY/);
    assert.throws(() => loadConfig({ OLYMPUS_DEPLOYER_KEY: 'curta' }), /24 caracteres/);
    assert.throws(() => loadConfig({ OLYMPUS_DEPLOYER_KEY: 'please-change-me-12345678901234' }), /placeholders/);
    assert.throws(
      () => loadConfig({ OLYMPUS_DEPLOYER_KEY: VALID_KEY, OLYMPUS_INTERNAL_KEY: VALID_KEY }),
      /diferente de OLYMPUS_INTERNAL_KEY/,
    );
  });

  test('verifyKey compara em tempo constante', () => {
    assert.equal(verifyKey(VALID_KEY, VALID_KEY), true);
    assert.equal(verifyKey('outra-chave', VALID_KEY), false);
    assert.equal(verifyKey('', VALID_KEY), false);
    assert.equal(verifyKey(undefined, VALID_KEY), false);
  });
});

describe('validadores de entrada e política do compose', () => {
  test('slug e gitRef', () => {
    assert.equal(validateSlug('kso-fy27'), 'kso-fy27');
    assert.throws(() => validateSlug('../etc'), /Slug inválido/);
    assert.throws(() => validateSlug('A'), /Slug inválido/);
    assert.equal(validateGitRef('main'), 'main');
    assert.equal(validateGitRef(''), null);
    assert.throws(() => validateGitRef('--upload-pack=evil'), /inválida/);
    assert.throws(() => validateGitRef('a..b'), /inválida/);
  });

  test('validateGitUrl bloqueia HTTP, credenciais na URL, SSRF e host fora da allowlist', () => {
    assert.equal(validateGitUrl('https://github.com/org/mod.git'), 'https://github.com/org/mod.git');
    assert.throws(() => validateGitUrl('http://github.com/org/mod.git'), /HTTPS/);
    assert.throws(() => validateGitUrl('file:///etc/passwd'), /HTTPS/);
    assert.throws(() => validateGitUrl('https://user:pass@github.com/org/mod.git'), /credenciais/);
    assert.throws(() => validateGitUrl('https://127.0.0.1/mod.git'), /não permitido/);
    assert.throws(() => validateGitUrl('https://169.254.169.254/latest'), /não permitido/);
    assert.throws(() => validateGitUrl('https://10.0.0.1/mod.git'), /não permitido/);
    assert.throws(() => validateGitUrl('https://172.18.0.2/mod.git'), /não permitido/);
    assert.throws(() => validateGitUrl('https://gitlab.com/org/mod.git', ['github.com']), /fora da lista/);
  });

  test('validateComposeContent bloqueia privileged, docker.sock, host network e ports', () => {
    assert.doesNotThrow(() => validateComposeContent(SAMPLE_COMPOSE));
    assert.throws(() => validateComposeContent('services:\n  a:\n    privileged: true\n'), /privileged/);
    assert.throws(() => validateComposeContent('volumes:\n  - /var/run/docker.sock:/var/run/docker.sock'), /docker\.sock/);
    assert.throws(() => validateComposeContent('services:\n  a:\n    network_mode: host\n'), /network_mode/);
    assert.throws(() => validateComposeContent('services:\n  a:\n    ports:\n      - "8091:8091"\n'), /portas no host/);
  });

  test('detectBaseUrl e redactSecrets', () => {
    assert.equal(detectBaseUrl(SAMPLE_COMPOSE, 'billing'), 'http://billing-module:8091');
    assert.equal(detectBaseUrl('services:\n  m:\n    expose:\n      - "8095"\n', 'demo'), 'http://demo-module:8095');
    assert.equal(redactSecrets('token=ghp_supersecret123 ok', ['ghp_supersecret123']), 'token=[REDACTED] ok');
  });
});

describe('fluxo HTTP e ciclo de vida completo', () => {
  test('/health é aberto e demais rotas exigem X-Olympus-Deployer-Key', async () => {
    const { baseUrl } = await start(async () => ({ stdout: '', stderr: '', code: 0 }));
    assert.equal((await fetch(`${baseUrl}/health`)).status, 200);
    assert.equal((await fetch(`${baseUrl}/modules`)).status, 401);
    assert.equal((await fetch(`${baseUrl}/modules`, { headers: { [DEPLOYER_KEY_HEADER]: 'errada' } })).status, 401);
  });

  test('instalar via Git (com redaction de token), listar, start, stop, logs e desinstalar', async () => {
    const calls = [];
    const runner = async (cmd, args, opts = {}) => {
      calls.push({ cmd, args, env: opts.env });
      if (cmd === 'git' && args[0] === 'clone') {
        const dest = args[args.length - 1];
        await fs.mkdir(path.join(dest, '.git'), { recursive: true });
        await fs.writeFile(path.join(dest, 'docker-compose.yml'), SAMPLE_COMPOSE);
        await fs.writeFile(path.join(dest, 'Dockerfile'), 'FROM scratch\n');
        await fs.writeFile(path.join(dest, '.env.example'), 'DB_PASSWORD=change-me\n');
        if (opts.onOutput) opts.onOutput('Cloning with secret ghp_mysecrettoken999\n');
        return { stdout: '', stderr: '', code: 0 };
      }
      if (cmd === 'docker' && args.includes('ps')) {
        return { stdout: JSON.stringify([{ Name: 'billing-module', Service: 'billing-module', State: 'running', Health: 'healthy' }]), stderr: '', code: 0 };
      }
      if (cmd === 'docker' && args.includes('logs')) {
        return { stdout: 'billing-module started ok\n', stderr: '', code: 0 };
      }
      if (opts.onOutput) opts.onOutput(`ok ${cmd} ${args.join(' ')}\n`);
      return { stdout: '', stderr: '', code: 0 };
    };

    const { req, dataDir } = await start(runner);
    const deployRes = await req('/modules/billing/deploy/git', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        gitUrl: 'https://github.com/org/olympus-billing.git',
        gitRef: 'main',
        gitToken: 'ghp_mysecrettoken999',
      }),
    });
    assert.equal(deployRes.status, 202);
    const { jobId } = await deployRes.json();
    const job = await waitForJob(req, jobId);
    assert.equal(job.status, 'SUCCEEDED');
    assert.equal(job.baseUrl, 'http://billing-module:8091');
    assert.doesNotMatch(job.logs, /ghp_mysecrettoken999/);
    assert.match(job.logs, /\[REDACTED\]/);

    const envFile = await fs.readFile(path.join(dataDir, 'billing', '.env'), 'utf8');
    assert.match(envFile, /^DB_PASSWORD=[a-f0-9]{32}$/m);

    const list = await (await req('/modules')).json();
    assert.equal(list.length, 1);
    assert.equal(list[0].slug, 'billing');
    assert.equal(list[0].runtimeStatus, 'RUNNING');

    assert.equal((await req('/modules/billing/stop', { method: 'POST' })).status, 200);
    assert.equal((await req('/modules/billing/start', { method: 'POST' })).status, 200);
    const rtLogs = await (await req('/modules/billing/logs?source=runtime&tail=50')).json();
    assert.match(rtLogs.logs, /billing-module started ok/);

    const del = await (await req('/modules/billing?purgeData=true', { method: 'DELETE' })).json();
    assert.equal(del.uninstalled, true);
    assert.equal(del.purgedData, true);
    assert.ok(calls.some((c) => c.cmd === 'docker' && c.args.includes('--volumes')));
  });

  test('upload .zip rejeita arquivo não-zip e zip-slip', async () => {
    const runner = async (cmd, args) => {
      if (cmd === 'unzip' && args[0] === '-Z' && args[1] === '-1') {
        return { stdout: '../evil.sh\ndocker-compose.yml\n', stderr: '', code: 0 };
      }
      return { stdout: '', stderr: '', code: 0 };
    };
    const { req } = await start(runner);
    const badMagic = await req('/modules/demo/deploy/zip', { method: 'POST', body: Buffer.from('not-a-zip') });
    assert.equal(badMagic.status, 400);

    const zipSlip = await req('/modules/demo/deploy/zip', {
      method: 'POST',
      body: Buffer.from([0x50, 0x4b, 0x03, 0x04, 0x00, 0x00]),
    });
    assert.equal(zipSlip.status, 202);
    const { jobId } = await zipSlip.json();
    const job = await waitForJob(req, jobId);
    assert.equal(job.status, 'FAILED');
    assert.match(job.error, /Entrada insegura/);
  });
});
