// Testes do mock OIDC (sem dependências): `cd docker/mock-oidc && node --test`
import assert from 'node:assert/strict';
import { createHash, createPublicKey, createVerify, randomBytes } from 'node:crypto';
import { createServer } from 'node:net';
import { after, describe, test } from 'node:test';
import vm from 'node:vm';

import { createMockServer, loadConfig, MOCK_CLAIM } from './server.mjs';

const LOCAL = { OLYMPUS_ENV: 'local', OLYMPUS_MOCK_OIDC_ENABLED: 'true' };
const REDIRECT = 'http://localhost:3000/api/auth/sso/mock/callback';

const servers = [];
after(() => servers.forEach((s) => s.close()));

function freePort() {
  return new Promise((resolve) => {
    const probe = createServer();
    probe.listen(0, '127.0.0.1', () => {
      const { port } = probe.address();
      probe.close(() => resolve(port));
    });
  });
}

async function start(extraEnv = {}) {
  const port = await freePort();
  const logs = [];
  const cfg = loadConfig({
    ...LOCAL,
    OLYMPUS_MOCK_OIDC_PORT: String(port),
    OLYMPUS_MOCK_OIDC_ISSUER: `http://127.0.0.1:${port}/default`,
    ...extraEnv,
  });
  const server = createMockServer(cfg, { log: (m) => logs.push(m) });
  await new Promise((resolve) => server.listen(port, '127.0.0.1', resolve));
  servers.push(server);
  return { cfg, logs, issuer: cfg.issuer, origin: `http://127.0.0.1:${port}` };
}

const pkce = () => {
  const verifier = randomBytes(32).toString('base64url');
  return { verifier, challenge: createHash('sha256').update(verifier).digest('base64url') };
};

function authorizeUrl(m, challenge, extra = {}) {
  const q = new URLSearchParams({
    response_type: 'code', client_id: 'olympus', redirect_uri: REDIRECT, scope: 'openid email profile',
    state: 'st-1', nonce: 'nonce-1', code_challenge: challenge, code_challenge_method: 'S256', ...extra,
  });
  return `${m.issuer}/authorize?${q}`;
}

const manual = (url, init = {}) => fetch(url, { redirect: 'manual', ...init });
const form = (obj, headers = {}) => ({
  method: 'POST',
  headers: { 'Content-Type': 'application/x-www-form-urlencoded', ...headers },
  body: new URLSearchParams(obj),
});

async function exchange(m, code, verifier, extra = {}) {
  return fetch(`${m.issuer}/token`, form({
    grant_type: 'authorization_code', code, redirect_uri: REDIRECT, client_id: 'olympus', code_verifier: verifier, ...extra,
  }));
}

function decode(jwt) {
  const [h, p] = jwt.split('.');
  return { header: JSON.parse(Buffer.from(h, 'base64url')), payload: JSON.parse(Buffer.from(p, 'base64url')) };
}

async function verifySignature(m, jwt) {
  const { header } = decode(jwt);
  const { keys } = await (await fetch(`${m.issuer}/jwks`)).json();
  const key = keys.find((k) => k.kid === header.kid);
  assert.ok(key, 'kid do token presente no JWKS');
  const [h, p, s] = jwt.split('.');
  return createVerify('RSA-SHA256').update(`${h}.${p}`).verify(createPublicKey({ key, format: 'jwk' }), Buffer.from(s, 'base64url'));
}

const codeFrom = (res) => {
  assert.equal(res.status, 302);
  const location = new URL(res.headers.get('location'));
  assert.equal(`${location.origin}${location.pathname}`, REDIRECT);
  assert.equal(location.searchParams.get('state'), 'st-1');
  return location.searchParams.get('code');
};

const ridFrom = (res) => new URL(res.headers.get('location'), 'http://x').searchParams.get('rid');

describe('travas do .env (loadConfig)', () => {
  test('recusa fora de OLYMPUS_ENV=local', () => {
    assert.throws(() => loadConfig({ OLYMPUS_MOCK_OIDC_ENABLED: 'true' }), /OLYMPUS_ENV/);
    assert.throws(() => loadConfig({ ...LOCAL, OLYMPUS_ENV: 'production' }), /precisa ser exatamente 'local'/);
  });
  test('recusa sem OLYMPUS_MOCK_OIDC_ENABLED=true e com perfil prod', () => {
    assert.throws(() => loadConfig({ OLYMPUS_ENV: 'local' }), /OLYMPUS_MOCK_OIDC_ENABLED/);
    assert.throws(() => loadConfig({ ...LOCAL, SPRING_PROFILES_ACTIVE: 'prod' }), /prod/);
  });
  test('okta e google exigem e-mail; okta exige URL https', () => {
    assert.throws(() => loadConfig({ ...LOCAL, OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'google' }), /OLYMPUS_MOCK_OIDC_EMAIL/);
    assert.throws(() => loadConfig({ ...LOCAL, OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'okta', OLYMPUS_MOCK_OIDC_EMAIL: 'a@b.com' }), /OKTA_URL/);
    assert.throws(() => loadConfig({ ...LOCAL, OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'okta', OLYMPUS_MOCK_OIDC_EMAIL: 'a@b.com', OLYMPUS_MOCK_OIDC_OKTA_URL: 'http://x.okta.com' }), /https/);
  });
  test('domínio: exige formato válido, e-mail dentro do domínio e e-mail OU domínio no okta/google', () => {
    const base = { ...LOCAL, OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'google' };
    assert.throws(() => loadConfig({ ...base, OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN: 'sem ponto' }), /EMAIL_DOMAIN inválido/);
    assert.throws(() => loadConfig({ ...base, OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN: 'acme.com', OLYMPUS_MOCK_OIDC_EMAIL: 'a@outra.com' }), /não pertence ao domínio/);
    assert.throws(() => loadConfig({ ...base, OLYMPUS_MOCK_OIDC_EMAIL: 'sem-arroba' }), /EMAIL inválido/);
    assert.equal(loadConfig({ ...base, OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN: '@ACME.com' }).domain, 'acme.com');
  });
  test('hd: derivado do domínio (Workspace), ausente para gmail.com, explícito vence', () => {
    const base = { ...LOCAL, OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'google' };
    assert.equal(loadConfig({ ...base, OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN: 'acme.com' }).hd, 'acme.com');
    assert.equal(loadConfig({ ...base, OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN: 'gmail.com' }).hd, '');
    assert.equal(loadConfig({ ...base, OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN: 'acme.com', OLYMPUS_MOCK_OIDC_GOOGLE_HD: 'outro.com' }).hd, 'outro.com');
    assert.equal(loadConfig({ ...LOCAL, OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'okta', OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN: 'acme.com', OLYMPUS_MOCK_OIDC_OKTA_URL: 'https://a.okta.com' }).hd, '');
  });
  test('valores inválidos são recusados', () => {
    assert.throws(() => loadConfig({ ...LOCAL, OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'azure' }), /inválido/);
    assert.throws(() => loadConfig({ ...LOCAL, OLYMPUS_MOCK_OIDC_SESSION_FALLBACK: 'x' }), /FALLBACK/);
    assert.throws(() => loadConfig({ ...LOCAL, OLYMPUS_MOCK_OIDC_PORT: 'abc' }), /PORT/);
  });
  test('padrões: modo none, issuer http://mock-oidc:9099/default', () => {
    const cfg = loadConfig(LOCAL);
    assert.equal(cfg.idp, 'none');
    assert.equal(cfg.issuer, 'http://mock-oidc:9099/default');
  });
});

describe('discovery, JWKS e validações do authorize', () => {
  test('discovery bate com o issuer e anuncia PKCE S256', async () => {
    const m = await start();
    const meta = await (await fetch(`${m.issuer}/.well-known/openid-configuration`)).json();
    assert.equal(meta.issuer, m.issuer);
    assert.equal(meta.jwks_uri, `${m.issuer}/jwks`);
    assert.deepEqual(meta.code_challenge_methods_supported, ['S256']);
    assert.equal((await fetch(`${m.origin}/isalive`)).status, 200);
  });
  test('recusa PKCE ausente e redirect_uri fora de localhost', async () => {
    const m = await start();
    const { challenge } = pkce();
    assert.equal((await manual(authorizeUrl(m, challenge, { code_challenge: '' }))).status, 400);
    assert.equal((await manual(authorizeUrl(m, challenge, { redirect_uri: 'https://evil.example/cb' }))).status, 400);
    assert.equal((await manual(authorizeUrl(m, challenge, { scope: 'email' }))).status, 400);
  });
});

describe('modo none (login local)', () => {
  test('fluxo completo: login, token com e-mail + claim de mock, userinfo e reuso do code', async () => {
    const m = await start({ OLYMPUS_MOCK_OIDC_EMAIL: 'dev@example.com' });
    const { verifier, challenge } = pkce();
    const page = await manual(authorizeUrl(m, challenge));
    assert.equal(page.status, 200);
    const html = await page.text();
    assert.match(html, /SSO MOCK/);
    assert.match(html, /value="dev@example.com"/);
    const rid = /name="rid" value="([^"]+)"/.exec(html)[1];

    const code = codeFrom(await manual(`${m.issuer}/authorize/login`, form({ rid, email: ' Dev@Example.com ' })));
    const tokenRes = await exchange(m, code, verifier);
    assert.equal(tokenRes.status, 200);
    const token = await tokenRes.json();
    const { header, payload } = decode(token.id_token);
    assert.equal(header.alg, 'RS256');
    assert.equal(await verifySignature(m, token.id_token), true);
    assert.equal(payload.iss, m.issuer);
    assert.equal(payload.aud, 'olympus');
    assert.equal(payload.nonce, 'nonce-1');
    assert.equal(payload.email, 'dev@example.com');
    assert.equal(payload.email_verified, true);
    assert.equal(payload[MOCK_CLAIM], 'local');
    assert.equal(payload.hd, undefined);

    const info = await (await fetch(`${m.issuer}/userinfo`, { headers: { Authorization: `Bearer ${token.access_token}` } })).json();
    assert.equal(info.sub, payload.sub);
    assert.equal(info.email, 'dev@example.com');
    assert.equal((await fetch(`${m.issuer}/userinfo`)).status, 401);

    assert.equal((await exchange(m, code, verifier)).status, 400, 'code é de uso único');
    assert.ok(m.logs.some((l) => l.includes('SSO MOCK') && l.includes('dev@example.com')), 'log destacado de SSO MOCK');
  });
  test('code_verifier errado e redirect_uri diferente falham', async () => {
    const m = await start();
    const { challenge } = pkce();
    const rid = /name="rid" value="([^"]+)"/.exec(await (await manual(authorizeUrl(m, challenge))).text())[1];
    const code = codeFrom(await manual(`${m.issuer}/authorize/login`, form({ rid, email: 'a@b.com' })));
    assert.equal((await exchange(m, code, 'outro-verifier')).status, 400);

    const rid2 = /name="rid" value="([^"]+)"/.exec(await (await manual(authorizeUrl(m, challenge))).text())[1];
    const verifier = 'v';
    const code2 = codeFrom(await manual(`${m.issuer}/authorize/login`, form({ rid: rid2, email: 'a@b.com' })));
    assert.equal((await exchange(m, code2, verifier, { redirect_uri: 'http://localhost:3000/x' })).status, 400);
  });
  test('e-mail inválido volta ao formulário; cancelar devolve access_denied; gate não existe', async () => {
    const m = await start();
    const { challenge } = pkce();
    const rid = /name="rid" value="([^"]+)"/.exec(await (await manual(authorizeUrl(m, challenge))).text())[1];
    assert.equal((await manual(`${m.issuer}/authorize/login`, form({ rid, email: 'sem-arroba' }))).status, 200);
    const cancel = await manual(`${m.issuer}/cancel?rid=${rid}`);
    assert.equal(new URL(cancel.headers.get('location')).searchParams.get('error'), 'access_denied');
    assert.equal((await manual(`${m.issuer}/gate?rid=${rid}`)).status, 404);
  });
  test('email_verified=false configurável', async () => {
    const m = await start({ OLYMPUS_MOCK_OIDC_EMAIL_VERIFIED: 'false' });
    const { verifier, challenge } = pkce();
    const rid = /name="rid" value="([^"]+)"/.exec(await (await manual(authorizeUrl(m, challenge))).text())[1];
    const code = codeFrom(await manual(`${m.issuer}/authorize/login`, form({ rid, email: 'a@b.com' })));
    const { payload } = decode((await (await exchange(m, code, verifier)).json()).id_token);
    assert.equal(payload.email_verified, false);
  });
});

describe('modo okta (gate de sessão)', () => {
  const env = {
    OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'okta',
    OLYMPUS_MOCK_OIDC_EMAIL: 'Maciel@Example.com',
    OLYMPUS_MOCK_OIDC_OKTA_URL: 'https://acme.okta.com/qualquer/path',
  };

  test('authorize leva ao gate, que traz a URL de probe do Okta e o e-mail do .env', async () => {
    const m = await start(env);
    const { challenge } = pkce();
    const res = await manual(authorizeUrl(m, challenge));
    assert.equal(res.status, 302);
    const gate = await manual(new URL(res.headers.get('location'), m.origin));
    const html = await gate.text();
    assert.equal(gate.status, 200);
    assert.match(html, /https:\/\/acme\.okta\.com\/login\/login\.htm\?fromURI=%2Ffavicon\.ico/);
    assert.match(html, /maciel@example\.com/);
    assert.match(gate.headers.get('content-security-policy'), /img-src https:/);
  });

  test('o script embutido do gate é JavaScript válido', async () => {
    const m = await start(env);
    const { challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
    const html = await (await manual(`${m.issuer}/gate?rid=${rid}`)).text();
    const script = /<script nonce="[^"]+">([\s\S]*)<\/script>/.exec(html)[1];
    assert.doesNotThrow(() => new vm.Script(script));
  });

  test('sem sessão: envia ao login do Okta e marca a 2ª tentativa; só então a confirmação manual vale', async () => {
    const m = await start(env);
    const { verifier, challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));

    const noCookie = await manual(`${m.issuer}/gate/result`, form({ rid, how: 'manual' }));
    assert.equal(noCookie.status, 403, 'confirmação manual exige ter sido enviado ao login antes');

    const toLogin = await manual(`${m.issuer}/gate/login?rid=${rid}`);
    assert.equal(toLogin.headers.get('location'), 'https://acme.okta.com/');
    const cookie = toLogin.headers.get('set-cookie').split(';')[0];
    assert.match(cookie, /^mock_gate_sent=okta$/);

    const confirmed = await manual(`${m.issuer}/gate/result`, form({ rid, how: 'manual' }, { Cookie: cookie }));
    const code = codeFrom(confirmed);
    assert.match(confirmed.headers.get('set-cookie'), /Max-Age=0/);
    const { payload } = decode((await (await exchange(m, code, verifier)).json()).id_token);
    assert.equal(payload.email, 'maciel@example.com');
    assert.equal(payload[MOCK_CLAIM], 'okta');
    assert.ok(m.logs.some((l) => l.includes('CONFIRMADA MANUALMENTE') && l.includes('maciel@example.com')));
  });

  test('sessão detectada pelo navegador (probe) passa sem cookie', async () => {
    const m = await start(env);
    const { challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
    const code = codeFrom(await manual(`${m.issuer}/gate/result`, form({ rid, how: 'probe' })));
    assert.ok(code);
    assert.ok(m.logs.some((l) => l.includes('sessão detectada pelo navegador')));
  });

  test('FALLBACK=deny recusa a confirmação manual, mesmo com cookie', async () => {
    const m = await start({ ...env, OLYMPUS_MOCK_OIDC_SESSION_FALLBACK: 'deny' });
    const { challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
    const res = await manual(`${m.issuer}/gate/result`, form({ rid, how: 'manual' }, { Cookie: 'mock_gate_sent=okta' }));
    assert.equal(res.status, 403);
    const gate = await (await manual(`${m.issuer}/gate?rid=${rid}`, { headers: { Cookie: 'mock_gate_sent=okta' } })).text();
    assert.doesNotMatch(gate, /id="b-confirm"/);
  });

  test('pedido expirado/desconhecido e how inválido', async () => {
    const m = await start(env);
    assert.equal((await manual(`${m.issuer}/gate?rid=nope`)).status, 400);
    assert.equal((await manual(`${m.issuer}/gate/login?rid=nope`)).status, 400);
    assert.equal((await manual(`${m.issuer}/gate/result`, form({ rid: 'nope', how: 'probe' }))).status, 400);
    const { challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
    assert.equal((await manual(`${m.issuer}/gate/result`, form({ rid, how: 'xyz' }))).status, 400);
  });
});

describe('modo okta com domínio (pessoas do domínio já cadastradas)', () => {
  const env = {
    OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'okta',
    OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN: 'acme.com',
    OLYMPUS_MOCK_OIDC_OKTA_URL: 'https://acme.okta.com',
  };

  test('o gate pede o e-mail do domínio e o script é válido', async () => {
    const m = await start(env);
    const { challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
    const html = await (await manual(`${m.issuer}/gate?rid=${rid}`)).text();
    assert.match(html, /id="f-email"/);
    assert.match(html, /@acme\.com/);
    const script = /<script nonce="[^"]+">([\s\S]*)<\/script>/.exec(html)[1];
    assert.doesNotThrow(() => new vm.Script(script));
  });

  test('aceita o e-mail completo ou só a parte local e emite o token desse e-mail', async () => {
    const m = await start(env);
    for (const [typed, expected] of [['Ana@Acme.com', 'ana@acme.com'], ['bruno', 'bruno@acme.com']]) {
      const { verifier, challenge } = pkce();
      const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
      const code = codeFrom(await manual(`${m.issuer}/gate/result`, form({ rid, how: 'probe', email: typed })));
      const { payload } = decode((await (await exchange(m, code, verifier)).json()).id_token);
      assert.equal(payload.email, expected);
      assert.equal(payload[MOCK_CLAIM], 'okta');
    }
    assert.ok(m.logs.some((l) => l.includes('Domínio permitido: @acme.com')));
  });

  test('recusa e-mail de outro domínio, ausente ou malformado (e não consome o pedido)', async () => {
    const m = await start(env);
    const { challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
    for (const email of ['alguem@outra.com', '', 'a@b@acme.com', 'x y@acme.com']) {
      assert.equal((await manual(`${m.issuer}/gate/result`, form({ rid, how: 'probe', email }))).status, 400, email);
    }
    assert.equal((await manual(`${m.issuer}/gate/result`, form({ rid, how: 'probe', email: 'ok@acme.com' }))).status, 302);
  });

  test('a confirmação manual também exige e-mail do domínio', async () => {
    const m = await start(env);
    const { challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
    const cookie = { Cookie: 'mock_gate_sent=okta' };
    assert.equal((await manual(`${m.issuer}/gate/result`, form({ rid, how: 'manual', email: 'x@outra.com' }, cookie))).status, 400);
    assert.equal((await manual(`${m.issuer}/gate/result`, form({ rid, how: 'manual', email: 'x@acme.com' }, cookie))).status, 302);
  });

  test('modo none também restringe ao domínio', async () => {
    const m = await start({ OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN: 'acme.com' });
    const { challenge } = pkce();
    const rid = /name="rid" value="([^"]+)"/.exec(await (await manual(authorizeUrl(m, challenge))).text())[1];
    assert.equal((await manual(`${m.issuer}/authorize/login`, form({ rid, email: 'a@outra.com' }))).status, 200);
    assert.equal((await manual(`${m.issuer}/authorize/login`, form({ rid, email: 'carla' }))).status, 302);
  });
});

describe('modo google (Gmail e Workspace)', () => {
  test('Gmail: sem hd; probe e login do Google por padrão', async () => {
    const m = await start({ OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'google', OLYMPUS_MOCK_OIDC_EMAIL: 'pessoa@gmail.com' });
    const { verifier, challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
    const gate = await (await manual(`${m.issuer}/gate?rid=${rid}`)).text();
    assert.match(gate, /accounts\.google\.com\/CheckCookie/);
    const login = await manual(`${m.issuer}/gate/login?rid=${rid}`);
    assert.match(login.headers.get('location'), /^https:\/\/accounts\.google\.com\/ServiceLogin/);
    const code = codeFrom(await manual(`${m.issuer}/gate/result`, form({ rid, how: 'probe' })));
    const { payload } = decode((await (await exchange(m, code, verifier)).json()).id_token);
    assert.equal(payload.email, 'pessoa@gmail.com');
    assert.equal(payload[MOCK_CLAIM], 'google');
    assert.equal(payload.hd, undefined);
  });
  test('Workspace: emite hd', async () => {
    const m = await start({
      OLYMPUS_MOCK_OIDC_SESSION_PROVIDER: 'google', OLYMPUS_MOCK_OIDC_EMAIL: 'pessoa@acme.com', OLYMPUS_MOCK_OIDC_GOOGLE_HD: 'ACME.com',
    });
    const { verifier, challenge } = pkce();
    const rid = ridFrom(await manual(authorizeUrl(m, challenge)));
    const code = codeFrom(await manual(`${m.issuer}/gate/result`, form({ rid, how: 'probe' })));
    const { payload } = decode((await (await exchange(m, code, verifier)).json()).id_token);
    assert.equal(payload.hd, 'acme.com');
  });
});
