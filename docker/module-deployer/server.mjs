#!/usr/bin/env node
// Olympus Module Deployer — serviço opt-in (docker-compose.deployer.yml).
// Gerencia o ciclo de vida de módulos hospedados (instalar via Git HTTPS ou .zip, atualizar, iniciar, parar, logs e
// desinstalar) sem precisar acessar o console do servidor.
//
// Segurança:
//   - Autenticação obrigatória em todas as rotas (exceto /health) por chave própria (OLYMPUS_DEPLOYER_KEY) no header
//     `X-Olympus-Deployer-Key` comparada em tempo constante (timingSafeEqual).
//   - Sem porta publicada no host; alcançável apenas pelo registry-service via rede isolada `olympus-deployer-net`.
//   - Todos os subprocessos rodam com spawn(..., { shell: false }); tokens Git nunca vão na URL nem nos logs.
//   - Valida política de segurança do docker-compose.yml do módulo antes de subir (sem privileged, docker.sock, host net
//     nem portas publicadas no host).
import http from 'node:http';
import { createHash, randomBytes, timingSafeEqual } from 'node:crypto';
import { spawn } from 'node:child_process';
import fs from 'node:fs/promises';
import { createWriteStream } from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { pathToFileURL } from 'node:url';

export const DEPLOYER_KEY_HEADER = 'x-olympus-deployer-key';
const SLUG_RE = /^[a-z][a-z0-9-]{1,39}$/;
const GIT_REF_RE = /^[A-Za-z0-9._/-]{1,120}$/;
const MAX_JSON_BODY = 64 * 1024;
const MAX_ZIP_ENTRIES = 10_000;
const MAX_LOG_CHARS = 120_000;

// ---------------------------------------------------------------------------------------------------------------------
// Configuração e validações puras
// ---------------------------------------------------------------------------------------------------------------------

function fail(msg) {
  throw new Error(`module-deployer RECUSADO: ${msg}`);
}

export function loadConfig(env = process.env) {
  const key = (env.OLYMPUS_DEPLOYER_KEY || '').trim();
  if (key.length < 24 || /change-me/i.test(key)) {
    fail('defina OLYMPUS_DEPLOYER_KEY com pelo menos 24 caracteres (chave exclusiva, sem placeholders).');
  }
  if (env.OLYMPUS_INTERNAL_KEY && key === env.OLYMPUS_INTERNAL_KEY.trim()) {
    fail('OLYMPUS_DEPLOYER_KEY deve ser diferente de OLYMPUS_INTERNAL_KEY.');
  }
  const port = Number.parseInt(env.OLYMPUS_DEPLOYER_PORT ?? '8099', 10);
  if (!Number.isInteger(port) || port < 0 || port > 65535) {
    fail(`OLYMPUS_DEPLOYER_PORT inválida: '${env.OLYMPUS_DEPLOYER_PORT}'.`);
  }
  const maxZipMb = Number.parseInt(env.OLYMPUS_DEPLOYER_MAX_ZIP_MB ?? '100', 10);
  if (!Number.isInteger(maxZipMb) || maxZipMb < 1 || maxZipMb > 512) {
    fail(`OLYMPUS_DEPLOYER_MAX_ZIP_MB inválida: '${env.OLYMPUS_DEPLOYER_MAX_ZIP_MB}'.`);
  }
  const allowedGitHosts = (env.OLYMPUS_DEPLOYER_ALLOWED_GIT_HOSTS || '')
    .split(',')
    .map((h) => h.trim().toLowerCase())
    .filter(Boolean);

  return {
    key,
    port,
    dataDir: path.resolve(env.OLYMPUS_DEPLOYER_DATA_DIR || '/data/modules'),
    sdkDir: env.OLYMPUS_DEPLOYER_SDK_DIR ? path.resolve(env.OLYMPUS_DEPLOYER_SDK_DIR) : '/olympus-sdk',
    maxZipBytes: maxZipMb * 1024 * 1024,
    allowedGitHosts,
  };
}

export function verifyKey(provided, expected) {
  if (typeof provided !== 'string' || !provided) return false;
  const a = createHash('sha256').update(provided).digest();
  const b = createHash('sha256').update(expected).digest();
  return timingSafeEqual(a, b);
}

export function validateSlug(slug) {
  if (typeof slug !== 'string' || !SLUG_RE.test(slug)) {
    throw httpError(400, 'Slug inválido: use 2 a 40 caracteres (letras minúsculas, números e hífen, iniciando por letra).');
  }
  return slug;
}

function isPrivateOrLocalHost(host) {
  const h = host.toLowerCase().replace(/^\[|\]$/g, '');
  if (h === 'localhost' || h === '::1' || h === '0.0.0.0' || h.endsWith('.local') || h.endsWith('.internal')) {
    return true;
  }
  if (/^127\./.test(h) || /^10\./.test(h) || /^192\.168\./.test(h) || /^169\.254\./.test(h)) return true;
  const m172 = h.match(/^172\.(\d+)\./);
  if (m172 && Number(m172[1]) >= 16 && Number(m172[1]) <= 31) return true;
  if (/^f[cd][0-9a-f]{2}:/i.test(h) || /^fe80:/i.test(h)) return true;
  return false;
}

export function validateGitUrl(raw, allowedHosts = []) {
  if (typeof raw !== 'string' || !raw.trim()) {
    throw httpError(400, 'URL do repositório Git é obrigatória.');
  }
  let url;
  try {
    url = new URL(raw.trim());
  } catch {
    throw httpError(400, 'URL Git inválida.');
  }
  if (url.protocol !== 'https:') {
    throw httpError(400, 'Apenas URLs Git HTTPS são permitidas.');
  }
  if (url.username || url.password) {
    throw httpError(400, 'Não inclua credenciais na URL Git; informe o token no campo dedicado.');
  }
  const host = url.hostname.toLowerCase();
  if (isPrivateOrLocalHost(host)) {
    throw httpError(400, `Host Git não permitido: '${host}'.`);
  }
  if (allowedHosts.length > 0 && !allowedHosts.includes(host)) {
    throw httpError(400, `Host Git '${host}' fora da lista permitida (${allowedHosts.join(', ')}).`);
  }
  return url.href;
}

export function validateGitRef(ref) {
  if (ref == null || String(ref).trim() === '') return null;
  const v = String(ref).trim();
  if (!GIT_REF_RE.test(v) || v.startsWith('-') || v.includes('..') || v.includes('//')) {
    throw httpError(400, 'Branch ou tag Git inválida.');
  }
  return v;
}

/** Verifica regras inegociáveis de segurança no docker-compose.yml do módulo antes de subir. */
export function validateComposeContent(yamlText) {
  const violations = [];
  if (/^\s*privileged\s*:\s*true\b/im.test(yamlText)) violations.push('privileged: true não é permitido');
  if (/docker\.sock/i.test(yamlText)) violations.push('montagem de docker.sock não é permitida');
  if (/^\s*network_mode\s*:\s*["']?host["']?\b/im.test(yamlText)) violations.push('network_mode: host não é permitido');
  if (/^\s*(pid|ipc)\s*:\s*["']?host["']?\b/im.test(yamlText)) violations.push('pid/ipc: host não é permitido');
  if (/^\s{2,}ports\s*:\s*$/im.test(yamlText) || /^\s{2,}ports\s*:\s*\[/im.test(yamlText)) {
    violations.push('módulos Olympus não podem publicar portas no host (use expose: na rede olympus-net)');
  }
  if (violations.length > 0) {
    throw httpError(400, `docker-compose.yml do módulo violou a política de segurança: ${violations.join('; ')}.`);
  }
}

/** Tenta inferir a URL interna do módulo (http://<service>:<port>) a partir do docker-compose.yml. */
export function detectBaseUrl(yamlText, slug) {
  const envMatch = yamlText.match(/OLYMPUS_MODULE_BASE_URL\s*:\s*["']?(?:\$\{[^:}]*:-)?(https?:\/\/[a-z0-9.-]+:\d+)/i);
  if (envMatch) return envMatch[1];
  const containerMatch = yamlText.match(/container_name\s*:\s*["']?([a-z0-9-]+-module)["']?/i);
  const exposeMatch = yamlText.match(/expose\s*:\s*\n\s*-\s*["']?(\d{2,5})["']?/i);
  if (containerMatch && exposeMatch) {
    return `http://${containerMatch[1]}:${exposeMatch[1]}`;
  }
  if (exposeMatch) {
    return `http://${slug}-module:${exposeMatch[1]}`;
  }
  return null;
}

export function redactSecrets(text, secrets = []) {
  let out = String(text ?? '');
  for (const s of secrets) {
    if (typeof s === 'string' && s.length >= 6) {
      out = out.split(s).join('[REDACTED]');
    }
  }
  return out;
}

function httpError(status, message) {
  const err = new Error(message);
  err.status = status;
  return err;
}

// ---------------------------------------------------------------------------------------------------------------------
// Execução de comandos (sempre sem shell)
// ---------------------------------------------------------------------------------------------------------------------

export function defaultRunner(cmd, args, { cwd, env, onOutput } = {}) {
  return new Promise((resolve, reject) => {
    const child = spawn(cmd, args, { cwd, env: { ...process.env, ...env }, shell: false });
    let stdout = '';
    let stderr = '';
    const append = (chunk, isErr) => {
      const s = chunk.toString('utf8');
      if (isErr) stderr += s;
      else stdout += s;
      if (onOutput) onOutput(s);
    };
    child.stdout.on('data', (c) => append(c, false));
    child.stderr.on('data', (c) => append(c, true));
    child.on('error', reject);
    child.on('close', (code) => {
      if (code === 0) resolve({ stdout, stderr, code });
      else {
        const err = new Error(`Comando '${cmd}' falhou com código ${code}`);
        err.code = code;
        err.stdout = stdout;
        err.stderr = stderr;
        reject(err);
      }
    });
  });
}

async function exists(p) {
  try {
    await fs.access(p);
    return true;
  } catch {
    return false;
  }
}

async function prepareModuleEnv(dir, { sdkDir, githubToken }) {
  const envPath = path.join(dir, '.env');
  const examplePath = path.join(dir, '.env.example');
  let lines = [];
  if (await exists(envPath)) {
    lines = (await fs.readFile(envPath, 'utf8')).split('\n');
  } else if (await exists(examplePath)) {
    const pw = randomBytes(16).toString('hex');
    lines = (await fs.readFile(examplePath, 'utf8'))
      .split('\n')
      .map((l) => (/^DB_PASSWORD=/.test(l) ? `DB_PASSWORD=${pw}` : l));
  } else {
    lines = [`DB_PASSWORD=${randomBytes(16).toString('hex')}`];
  }

  const setVar = (name, value) => {
    const idx = lines.findIndex((l) => l.startsWith(`${name}=`));
    if (idx >= 0) lines[idx] = `${name}=${value}`;
    else lines.push(`${name}=${value}`);
  };

  if (sdkDir && (await exists(sdkDir))) {
    const exampleText = (await exists(examplePath)) ? await fs.readFile(examplePath, 'utf8') : '';
    const composeText = (await exists(path.join(dir, 'docker-compose.yml')))
      ? await fs.readFile(path.join(dir, 'docker-compose.yml'), 'utf8')
      : '';
    if (exampleText.includes('OLYMPUS_SDK_DIR') || composeText.includes('OLYMPUS_SDK_DIR')) {
      setVar('OLYMPUS_SDK_DIR', sdkDir);
    }
  }
  if (githubToken) {
    setVar('GITHUB_TOKEN', githubToken);
  }

  await fs.writeFile(envPath, `${lines.filter((l, i, arr) => i < arr.length - 1 || l !== '').join('\n')}\n`, { mode: 0o600 });
}

// ---------------------------------------------------------------------------------------------------------------------
// Servidor HTTP e gerenciador de jobs
// ---------------------------------------------------------------------------------------------------------------------

export function createDeployerServer(cfg, { runner = defaultRunner, log = console.log } = {}) {
  const jobs = new Map();
  const lastJobBySlug = new Map();
  const activeSlugs = new Set();

  const projectFor = (slug) => `olympus-mod-${slug}`;
  const dirFor = (slug) => {
    const target = path.resolve(cfg.dataDir, slug);
    if (!target.startsWith(`${cfg.dataDir}${path.sep}`)) {
      throw httpError(400, 'Caminho de módulo inválido.');
    }
    return target;
  };

  function startJob(slug, action, work) {
    if (activeSlugs.has(slug)) {
      throw httpError(409, `Já existe uma operação em andamento para o módulo '${slug}'.`);
    }
    const id = randomBytes(12).toString('hex');
    const job = {
      id,
      slug,
      action,
      status: 'RUNNING',
      startedAt: new Date().toISOString(),
      finishedAt: null,
      baseUrl: null,
      error: null,
      logs: '',
    };
    jobs.set(id, job);
    lastJobBySlug.set(slug, id);
    activeSlugs.add(slug);

    const appendLog = (chunk, secrets = []) => {
      job.logs += redactSecrets(chunk, [cfg.key, ...secrets]);
      if (job.logs.length > MAX_LOG_CHARS) {
        job.logs = `... [log truncado] ...\n${job.logs.slice(-MAX_LOG_CHARS)}`;
      }
    };

    Promise.resolve()
      .then(() => work(job, appendLog))
      .then((result) => {
        job.status = 'SUCCEEDED';
        job.baseUrl = result?.baseUrl ?? job.baseUrl;
        job.finishedAt = new Date().toISOString();
      })
      .catch((err) => {
        job.status = 'FAILED';
        job.error = redactSecrets(err.message || 'Erro desconhecido', [cfg.key]);
        job.finishedAt = new Date().toISOString();
        appendLog(`\n[ERRO] ${job.error}\n`);
      })
      .finally(() => {
        activeSlugs.delete(slug);
      });

    return job;
  }

  async function withGitAskpass(gitToken, fn) {
    if (!gitToken) return fn({});
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'olympus-git-'));
    const script = path.join(tmpDir, 'askpass.sh');
    try {
      await fs.writeFile(
        script,
        '#!/bin/sh\ncase "$1" in *Username*) printf "%s\\n" "x-access-token" ;; *) printf "%s\\n" "$OLYMPUS_GIT_TOKEN" ;; esac\n',
        { mode: 0o700 },
      );
      return await fn({
        GIT_ASKPASS: script,
        GIT_TERMINAL_PROMPT: '0',
        OLYMPUS_GIT_TOKEN: gitToken,
      });
    } finally {
      await fs.rm(tmpDir, { recursive: true, force: true });
    }
  }

  async function validateAndComposeUp(dir, slug, { githubToken, baseUrlOverride }, appendLog, secrets) {
    const composeFile = path.join(dir, 'docker-compose.yml');
    const dockerfile = path.join(dir, 'Dockerfile');
    if (!(await exists(composeFile))) {
      throw httpError(400, 'Código-fonte inválido: docker-compose.yml não encontrado na raiz do módulo.');
    }
    if (!(await exists(dockerfile))) {
      throw httpError(400, 'Código-fonte inválido: Dockerfile não encontrado na raiz do módulo.');
    }
    const yamlText = await fs.readFile(composeFile, 'utf8');
    validateComposeContent(yamlText);
    const detected = baseUrlOverride || detectBaseUrl(yamlText, slug);
    appendLog(`[deployer] Preparando .env do módulo '${slug}'...\n`, secrets);
    await prepareModuleEnv(dir, { sdkDir: cfg.sdkDir, githubToken });
    appendLog(`[deployer] Executando docker compose up -d --build (projeto ${projectFor(slug)})...\n`, secrets);
    await runner(
      'docker',
      ['compose', '-p', projectFor(slug), 'up', '-d', '--build', '--remove-orphans'],
      { cwd: dir, onOutput: (chunk) => appendLog(chunk, secrets) },
    );
    appendLog(`[deployer] Módulo '${slug}' iniciado com sucesso.\n`, secrets);
    return { baseUrl: detected };
  }

  async function inspectModule(slug) {
    const dir = dirFor(slug);
    const present = await exists(dir);
    const lastId = lastJobBySlug.get(slug);
    const lastJob = lastId ? jobs.get(lastId) : null;
    let containers = [];
    let runtimeStatus = present ? 'STOPPED' : 'ABSENT';
    if (present && (await exists(path.join(dir, 'docker-compose.yml')))) {
      try {
        const res = await runner('docker', ['compose', '-p', projectFor(slug), 'ps', '--format', 'json'], { cwd: dir });
        containers = parseComposePs(res.stdout);
        const running = containers.some((c) => /running|up/i.test(c.state));
        runtimeStatus = running ? 'RUNNING' : 'STOPPED';
      } catch {
        runtimeStatus = 'UNKNOWN';
      }
    }
    if (lastJob && lastJob.status === 'RUNNING') {
      runtimeStatus = lastJob.action === 'UPDATE' ? 'UPDATING' : 'INSTALLING';
    }
    return {
      slug,
      present,
      runtimeStatus,
      containers,
      lastJob: lastJob
        ? {
            id: lastJob.id,
            action: lastJob.action,
            status: lastJob.status,
            startedAt: lastJob.startedAt,
            finishedAt: lastJob.finishedAt,
            baseUrl: lastJob.baseUrl,
            error: lastJob.error,
          }
        : null,
    };
  }

  async function extractZipSafely(zipFile, destDir, appendLog) {
    const list = await runner('unzip', ['-Z', '-1', zipFile]);
    const entries = list.stdout.split('\n').map((l) => l.trim()).filter(Boolean);
    if (entries.length === 0) throw httpError(400, 'Arquivo .zip vazio.');
    if (entries.length > MAX_ZIP_ENTRIES) {
      throw httpError(400, `Arquivo .zip excede o limite de ${MAX_ZIP_ENTRIES} entradas.`);
    }
    for (const entry of entries) {
      if (entry.startsWith('/') || entry.startsWith('\\') || entry.split(/[\\/]/).includes('..')) {
        throw httpError(400, `Entrada insegura detectada no .zip: '${entry}'.`);
      }
    }
    const details = await runner('unzip', ['-Z', zipFile]);
    for (const line of details.stdout.split('\n')) {
      if (/^l[rwx-]{9}\s/.test(line.trim())) {
        throw httpError(400, 'Links simbólicos não são permitidos dentro do .zip do módulo.');
      }
    }

    const staging = await fs.mkdtemp(path.join(os.tmpdir(), 'olympus-zip-'));
    try {
      appendLog(`[deployer] Extraindo ${entries.length} entradas do arquivo .zip...\n`);
      await runner('unzip', ['-q', '-o', zipFile, '-d', staging]);
      const top = (await fs.readdir(staging)).filter((n) => n !== '__MACOSX');
      let sourceRoot = staging;
      if (top.length === 1) {
        const candidate = path.join(staging, top[0]);
        if ((await fs.stat(candidate)).isDirectory()) sourceRoot = candidate;
      }
      if (!(await exists(path.join(sourceRoot, 'docker-compose.yml')))) {
        throw httpError(400, 'docker-compose.yml não encontrado na raiz do arquivo .zip.');
      }
      validateComposeContent(await fs.readFile(path.join(sourceRoot, 'docker-compose.yml'), 'utf8'));

      const envBackup = (await exists(path.join(destDir, '.env')))
        ? await fs.readFile(path.join(destDir, '.env'), 'utf8')
        : null;
      await fs.rm(destDir, { recursive: true, force: true });
      await fs.mkdir(destDir, { recursive: true });
      await fs.cp(sourceRoot, destDir, { recursive: true });
      if (envBackup && !(await exists(path.join(destDir, '.env')))) {
        await fs.writeFile(path.join(destDir, '.env'), envBackup, { mode: 0o600 });
      }
    } finally {
      await fs.rm(staging, { recursive: true, force: true });
    }
  }

  async function handle(req, res) {
    const url = new URL(req.url, 'http://module-deployer');
    const pathname = url.pathname;
    const method = req.method;

    if (method === 'GET' && pathname === '/health') {
      return sendJson(res, 200, { status: 'UP' });
    }

    if (!verifyKey(req.headers[DEPLOYER_KEY_HEADER], cfg.key)) {
      return sendJson(res, 401, { error: 'Unauthorized: invalid deployer key' });
    }

    if (method === 'GET' && pathname === '/modules') {
      await fs.mkdir(cfg.dataDir, { recursive: true });
      const entries = await fs.readdir(cfg.dataDir, { withFileTypes: true });
      const slugs = entries.filter((e) => e.isDirectory() && SLUG_RE.test(e.name)).map((e) => e.name).sort();
      const result = [];
      for (const s of slugs) result.push(await inspectModule(s));
      return sendJson(res, 200, result);
    }

    const jobMatch = pathname.match(/^\/jobs\/([a-f0-9]{24})$/);
    if (method === 'GET' && jobMatch) {
      const job = jobs.get(jobMatch[1]);
      if (!job) return sendJson(res, 404, { error: 'Job não encontrado' });
      return sendJson(res, 200, job);
    }

    const modMatch = pathname.match(/^\/modules\/([^/]+)(?:\/(.*))?$/);
    if (!modMatch) return sendJson(res, 404, { error: 'Not found' });

    const slug = validateSlug(decodeURIComponent(modMatch[1]));
    const sub = modMatch[2] || '';

    if (method === 'GET' && sub === '') {
      return sendJson(res, 200, await inspectModule(slug));
    }

    if (method === 'POST' && sub === 'deploy/git') {
      const body = await readJson(req);
      const gitUrl = validateGitUrl(body.gitUrl, cfg.allowedGitHosts);
      const gitRef = validateGitRef(body.gitRef);
      const gitToken = typeof body.gitToken === 'string' && body.gitToken.trim() ? body.gitToken.trim() : null;
      const githubToken = typeof body.githubToken === 'string' && body.githubToken.trim() ? body.githubToken.trim() : null;
      const baseUrlOverride = typeof body.baseUrlOverride === 'string' && body.baseUrlOverride.trim()
        ? body.baseUrlOverride.trim()
        : null;
      const dir = dirFor(slug);
      const isUpdate = await exists(path.join(dir, '.git'));
      const secrets = [gitToken, githubToken].filter(Boolean);

      const job = startJob(slug, isUpdate ? 'UPDATE' : 'INSTALL', async (_j, appendLog) => {
        await fs.mkdir(cfg.dataDir, { recursive: true });
        await withGitAskpass(gitToken, async (gitEnv) => {
          if (await exists(path.join(dir, '.git'))) {
            appendLog(`[deployer] Atualizando repositório Git em ${slug}...\n`, secrets);
            await runner('git', ['remote', 'set-url', 'origin', gitUrl], { cwd: dir, env: gitEnv });
            await runner('git', ['fetch', '--depth', '1', 'origin', ...(gitRef ? [gitRef] : [])], {
              cwd: dir,
              env: gitEnv,
              onOutput: (c) => appendLog(c, secrets),
            });
            await runner('git', ['checkout', '--force', 'FETCH_HEAD'], {
              cwd: dir,
              env: gitEnv,
              onOutput: (c) => appendLog(c, secrets),
            });
          } else {
            await fs.rm(dir, { recursive: true, force: true });
            appendLog(`[deployer] Clonando ${gitUrl}${gitRef ? ` (${gitRef})` : ''}...\n`, secrets);
            const args = ['clone', '--depth', '1'];
            if (gitRef) args.push('--branch', gitRef);
            args.push('--', gitUrl, dir);
            await runner('git', args, { env: gitEnv, onOutput: (c) => appendLog(c, secrets) });
          }
        });
        return validateAndComposeUp(dir, slug, { githubToken, baseUrlOverride }, appendLog, secrets);
      });
      log(`[module-deployer] job ${job.id} (${job.action}) iniciado para '${slug}' via Git`);
      return sendJson(res, 202, { jobId: job.id, slug, action: job.action, status: job.status });
    }

    if (method === 'POST' && sub === 'deploy/zip') {
      const githubToken = typeof req.headers['x-module-github-token'] === 'string'
        ? req.headers['x-module-github-token'].trim() || null
        : null;
      const baseUrlOverride = url.searchParams.get('baseUrlOverride')?.trim() || null;
      const tmpZip = path.join(os.tmpdir(), `olympus-mod-${slug}-${randomBytes(8).toString('hex')}.zip`);
      await streamToFile(req, tmpZip, cfg.maxZipBytes);
      const head = await readFirstBytes(tmpZip, 4);
      if (!(head[0] === 0x50 && head[1] === 0x4b && (head[2] === 0x03 || head[2] === 0x05))) {
        await fs.rm(tmpZip, { force: true });
        throw httpError(400, 'Arquivo inválido: envie um .zip válido.');
      }
      const dir = dirFor(slug);
      const isUpdate = await exists(dir);
      const secrets = [githubToken].filter(Boolean);
      const job = startJob(slug, isUpdate ? 'UPDATE' : 'INSTALL', async (_j, appendLog) => {
        try {
          await fs.mkdir(cfg.dataDir, { recursive: true });
          await extractZipSafely(tmpZip, dir, appendLog);
          return await validateAndComposeUp(dir, slug, { githubToken, baseUrlOverride }, appendLog, secrets);
        } finally {
          await fs.rm(tmpZip, { force: true });
        }
      });
      log(`[module-deployer] job ${job.id} (${job.action}) iniciado para '${slug}' via ZIP`);
      return sendJson(res, 202, { jobId: job.id, slug, action: job.action, status: job.status });
    }

    if (method === 'POST' && sub === 'start') {
      const dir = dirFor(slug);
      if (!(await exists(path.join(dir, 'docker-compose.yml')))) {
        throw httpError(404, `Módulo '${slug}' não instalado.`);
      }
      await runner('docker', ['compose', '-p', projectFor(slug), 'up', '-d', '--no-build'], { cwd: dir });
      return sendJson(res, 200, await inspectModule(slug));
    }

    if (method === 'POST' && sub === 'stop') {
      const dir = dirFor(slug);
      if (!(await exists(path.join(dir, 'docker-compose.yml')))) {
        throw httpError(404, `Módulo '${slug}' não instalado.`);
      }
      await runner('docker', ['compose', '-p', projectFor(slug), 'stop'], { cwd: dir });
      return sendJson(res, 200, await inspectModule(slug));
    }

    if (method === 'DELETE' && sub === '') {
      const purgeData = url.searchParams.get('purgeData') === 'true';
      const dir = dirFor(slug);
      if (await exists(path.join(dir, 'docker-compose.yml'))) {
        const args = ['compose', '-p', projectFor(slug), 'down', '--remove-orphans'];
        if (purgeData) args.push('--volumes');
        await runner('docker', args, { cwd: dir });
      }
      await fs.rm(dir, { recursive: true, force: true });
      return sendJson(res, 200, { slug, uninstalled: true, purgedData: purgeData });
    }

    if (method === 'GET' && sub === 'logs') {
      const source = (url.searchParams.get('source') || 'job').toLowerCase();
      const tail = Math.min(Math.max(Number.parseInt(url.searchParams.get('tail') || '200', 10) || 200, 10), 2000);
      if (source === 'runtime') {
        const dir = dirFor(slug);
        if (!(await exists(path.join(dir, 'docker-compose.yml')))) {
          return sendJson(res, 200, { source: 'runtime', status: 'ABSENT', logs: '' });
        }
        const resLogs = await runner(
          'docker',
          ['compose', '-p', projectFor(slug), 'logs', '--no-color', '--tail', String(tail)],
          { cwd: dir },
        );
        return sendJson(res, 200, {
          source: 'runtime',
          status: 'OK',
          logs: redactSecrets(resLogs.stdout + resLogs.stderr, [cfg.key]),
        });
      }
      const lastId = lastJobBySlug.get(slug);
      const job = lastId ? jobs.get(lastId) : null;
      return sendJson(res, 200, {
        source: 'job',
        jobId: job?.id ?? null,
        status: job?.status ?? 'NONE',
        error: job?.error ?? null,
        logs: job?.logs ?? '',
      });
    }

    return sendJson(res, 404, { error: 'Not found' });
  }

  return http.createServer((req, res) => {
    handle(req, res).catch((err) => {
      const status = err.status || 500;
      const message = redactSecrets(err.message || 'Erro interno no deployer', [cfg.key]);
      if (status >= 500) log(`[module-deployer] erro: ${message}`);
      if (!res.headersSent) sendJson(res, status, { error: message });
    });
  });
}

function parseComposePs(stdout) {
  const out = [];
  const trimmed = String(stdout ?? '').trim();
  if (!trimmed) return out;
  const parseItem = (o) => ({
    name: o.Name || o.Service || '',
    service: o.Service || '',
    state: o.State || '',
    health: o.Health || '',
  });
  try {
    const parsed = JSON.parse(trimmed);
    if (Array.isArray(parsed)) return parsed.map(parseItem);
    return [parseItem(parsed)];
  } catch {
    for (const line of trimmed.split('\n')) {
      try {
        out.push(parseItem(JSON.parse(line)));
      } catch {
        // ignore non-json lines
      }
    }
    return out;
  }
}

function sendJson(res, status, obj) {
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff',
  });
  res.end(JSON.stringify(obj));
}

function readJson(req) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on('data', (c) => {
      size += c.length;
      if (size > MAX_JSON_BODY) {
        reject(httpError(413, 'Payload muito grande.'));
        req.destroy();
        return;
      }
      chunks.push(c);
    });
    req.on('end', () => {
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}'));
      } catch {
        reject(httpError(400, 'JSON inválido.'));
      }
    });
    req.on('error', reject);
  });
}

function streamToFile(req, destPath, maxBytes) {
  return new Promise((resolve, reject) => {
    let size = 0;
    let settled = false;
    const ws = createWriteStream(destPath, { mode: 0o600 });
    const abort = (err) => {
      if (settled) return;
      settled = true;
      ws.destroy();
      fs.rm(destPath, { force: true }).finally(() => reject(err));
    };
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > maxBytes) {
        req.destroy();
        abort(httpError(413, `Arquivo .zip excede o limite de ${Math.round(maxBytes / (1024 * 1024))} MB.`));
      }
    });
    req.on('error', abort);
    ws.on('error', abort);
    ws.on('finish', () => {
      if (!settled) {
        settled = true;
        resolve(size);
      }
    });
    req.pipe(ws);
  });
}

async function readFirstBytes(filePath, n) {
  const fh = await fs.open(filePath, 'r');
  try {
    const buf = Buffer.alloc(n);
    await fh.read(buf, 0, n, 0);
    return buf;
  } finally {
    await fh.close();
  }
}

function main() {
  let cfg;
  try {
    cfg = loadConfig();
  } catch (err) {
    console.error(err.message);
    process.exit(1);
  }
  createDeployerServer(cfg).listen(cfg.port, '0.0.0.0', () => {
    console.log(`[module-deployer] pronto na porta ${cfg.port} (dataDir=${cfg.dataDir})`);
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) main();
