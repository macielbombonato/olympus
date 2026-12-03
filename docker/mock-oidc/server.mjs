#!/usr/bin/env node
// Mock OIDC (Authorization Code + PKCE) do Olympus. SOMENTE DESENVOLVIMENTO LOCAL (docs/sso.md#teste-local-com-o-mock-oidc).
//
// Três modos, escolhidos por OLYMPUS_MOCK_OIDC_SESSION_PROVIDER:
//   none   tela local pedindo o e-mail (pré-preenchido com OLYMPUS_MOCK_OIDC_EMAIL, se houver).
//   okta   "gate" de sessão do Okta: o navegador verifica se há sessão ativa no Okta real; se não houver, é enviado
//          à tela de login do Okta e, na segunda tentativa, passa pela verificação.
//   google idem, para o Google (Gmail ou Workspace).
// O e-mail do token é, em ordem: o digitado na tela do mock, restrito ao domínio OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN (quando
// definido: só quem é desse domínio e já está cadastrado no Olympus entra), ou o fixo de OLYMPUS_MOCK_OIDC_EMAIL.
// O token leva ainda o claim `olympus_sso_mock`, que o auth-service
// usa para destacar no log que o login foi feito via SSO MOCK (e para recusar esse token fora do modo de desenvolvimento).
//
// LIMITE (honesto): o navegador NÃO consegue ler a sessão de outro site (same-origin policy). A verificação é uma
// heurística de melhor esforço feita pelo próprio navegador (imagem que só carrega com sessão ativa) e, se o navegador a
// bloquear, o usuário pode confirmar manualmente. Ela não identifica QUEM está logado: o e-mail vem do .env.
import http from 'node:http';
import { createHash, generateKeyPairSync, randomBytes, sign as rsaSign } from 'node:crypto';
import { pathToFileURL } from 'node:url';

export const IDPS = ['none', 'okta', 'google'];
const LABEL = { none: 'Login local', okta: 'Okta', google: 'Google' };
/** Claim lido pelo auth-service (SsoClaims.MOCK_CLAIM). Valor = idp simulado. */
export const MOCK_CLAIM = 'olympus_sso_mock';
const GATE_COOKIE = 'mock_gate_sent';
const CODE_TTL_MS = 60_000;
const REQUEST_TTL_MS = 10 * 60_000;
const TOKEN_TTL_S = 3600;
const BODY_LIMIT = 16 * 1024;
const EMAIL_RE = /^[^\s@]+@[^\s@]+$/;
const DOMAIN_RE = /^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$/;
const CONSUMER_GOOGLE_DOMAINS = ['gmail.com', 'googlemail.com'];

const GOOGLE_PROBE =
  'https://accounts.google.com/CheckCookie?continue=' +
  encodeURIComponent('https://www.google.com/intl/en/images/logos/accounts_logo.png') +
  '&skipvpage=true';
const GOOGLE_LOGIN = 'https://accounts.google.com/ServiceLogin?continue=' + encodeURIComponent('https://myaccount.google.com/');

// ---------------------------------------------------------------------------------------------------------------------
// Configuração (.env) e travas
// ---------------------------------------------------------------------------------------------------------------------

function fail(message) {
  throw new Error(`mock-oidc RECUSADO: ${message}`);
}

function httpsUrl(name, value) {
  let url;
  try {
    url = new URL(value);
  } catch {
    return fail(`${name} não é uma URL válida: '${value}'.`);
  }
  if (url.protocol !== 'https:' || url.username || url.password) {
    return fail(`${name} precisa ser uma URL https:// sem credenciais.`);
  }
  return url;
}

/** Lê e valida o ambiente. Lança Error('mock-oidc RECUSADO: …') quando o mock não pode rodar. */
export function loadConfig(env = process.env) {
  if (env.OLYMPUS_ENV !== 'local') {
    fail(`OLYMPUS_ENV='${env.OLYMPUS_ENV ?? ''}' (precisa ser exatamente 'local'; o mock é só para desenvolvimento local).`);
  }
  if (env.OLYMPUS_MOCK_OIDC_ENABLED !== 'true') {
    fail('defina OLYMPUS_MOCK_OIDC_ENABLED=true no .env para habilitar o mock.');
  }
  if (/prod/i.test(env.SPRING_PROFILES_ACTIVE ?? '')) {
    fail("SPRING_PROFILES_ACTIVE contém 'prod'.");
  }
  const port = Number.parseInt(env.OLYMPUS_MOCK_OIDC_PORT ?? '9099', 10);
  if (!Number.isInteger(port) || port < 0 || port > 65535) {
    fail(`OLYMPUS_MOCK_OIDC_PORT inválida: '${env.OLYMPUS_MOCK_OIDC_PORT}'.`);
  }
  const idp = (env.OLYMPUS_MOCK_OIDC_SESSION_PROVIDER || 'none').trim().toLowerCase();
  if (!IDPS.includes(idp)) {
    fail(`OLYMPUS_MOCK_OIDC_SESSION_PROVIDER='${idp}' inválido (use ${IDPS.join(', ')}).`);
  }
  const email = (env.OLYMPUS_MOCK_OIDC_EMAIL || '').trim().toLowerCase();
  const domain = (env.OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN || '').trim().toLowerCase().replace(/^@/, '');
  if (domain && !DOMAIN_RE.test(domain)) {
    fail(`OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN inválido: '${domain}' (ex.: empresa.com).`);
  }
  if (email && !EMAIL_RE.test(email)) {
    fail(`OLYMPUS_MOCK_OIDC_EMAIL inválido: '${email}'.`);
  }
  if (email && domain && !email.endsWith(`@${domain}`)) {
    fail(`OLYMPUS_MOCK_OIDC_EMAIL ('${email}') não pertence ao domínio OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN ('${domain}').`);
  }
  if (idp !== 'none' && !email && !domain) {
    fail(`com OLYMPUS_MOCK_OIDC_SESSION_PROVIDER=${idp}, defina OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN (qualquer pessoa do domínio já cadastrada no Olympus) ou OLYMPUS_MOCK_OIDC_EMAIL (um e-mail fixo).`);
  }
  const fallback = (env.OLYMPUS_MOCK_OIDC_SESSION_FALLBACK || 'confirm').trim().toLowerCase();
  if (!['confirm', 'deny'].includes(fallback)) {
    fail(`OLYMPUS_MOCK_OIDC_SESSION_FALLBACK='${fallback}' inválido (use confirm ou deny).`);
  }

  let probeUrl = null;
  let loginUrl = null;
  if (idp === 'okta') {
    if (!env.OLYMPUS_MOCK_OIDC_OKTA_URL) {
      fail('com OLYMPUS_MOCK_OIDC_SESSION_PROVIDER=okta, defina OLYMPUS_MOCK_OIDC_OKTA_URL (ex.: https://sua-org.okta.com).');
    }
    const origin = httpsUrl('OLYMPUS_MOCK_OIDC_OKTA_URL', env.OLYMPUS_MOCK_OIDC_OKTA_URL).origin;
    // Se há sessão, o login do Okta redireciona direto para o fromURI (um favicon); sem sessão devolve HTML (onerror).
    probeUrl = httpsUrl('OLYMPUS_MOCK_OIDC_OKTA_PROBE_URL', env.OLYMPUS_MOCK_OIDC_OKTA_PROBE_URL
      || `${origin}/login/login.htm?fromURI=${encodeURIComponent('/favicon.ico')}`).href;
    loginUrl = httpsUrl('OLYMPUS_MOCK_OIDC_OKTA_LOGIN_URL', env.OLYMPUS_MOCK_OIDC_OKTA_LOGIN_URL || `${origin}/`).href;
  } else if (idp === 'google') {
    probeUrl = httpsUrl('OLYMPUS_MOCK_OIDC_GOOGLE_PROBE_URL', env.OLYMPUS_MOCK_OIDC_GOOGLE_PROBE_URL || GOOGLE_PROBE).href;
    loginUrl = httpsUrl('OLYMPUS_MOCK_OIDC_GOOGLE_LOGIN_URL', env.OLYMPUS_MOCK_OIDC_GOOGLE_LOGIN_URL || GOOGLE_LOGIN).href;
  }
  // Workspace: o Google envia `hd` com o domínio; para contas Gmail não existe. Sem GOOGLE_HD explícito, deriva do domínio.
  const hdExplicit = (env.OLYMPUS_MOCK_OIDC_GOOGLE_HD || '').trim().toLowerCase();
  const hd = hdExplicit || (domain && !CONSUMER_GOOGLE_DOMAINS.includes(domain) ? domain : '');
  const redirectHosts = (env.OLYMPUS_MOCK_OIDC_REDIRECT_HOSTS || 'localhost,127.0.0.1')
    .split(',').map((h) => h.trim().toLowerCase()).filter(Boolean);

  return {
    port,
    issuer: (env.OLYMPUS_MOCK_OIDC_ISSUER || `http://mock-oidc:${port}/default`).replace(/\/+$/, ''),
    idp,
    email,
    domain,
    emailVerified: (env.OLYMPUS_MOCK_OIDC_EMAIL_VERIFIED ?? 'true').trim().toLowerCase() !== 'false',
    hd: idp === 'google' ? hd : '',
    fallback,
    probeUrl,
    loginUrl,
    redirectHosts,
  };
}

// ---------------------------------------------------------------------------------------------------------------------
// Utilidades
// ---------------------------------------------------------------------------------------------------------------------

const b64url = (buf) => Buffer.from(buf).toString('base64url');
const sha256b64url = (text) => createHash('sha256').update(text).digest('base64url');
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
const clean = (v) => String(v ?? '').replace(/[\u0000-\u001f\u007f]/g, ' ').slice(0, 200);

function banner(lines) {
  const bar = '#'.repeat(78);
  return ['', bar, ...lines.map((l) => `#  ${l}`), bar].join('\n');
}

function parseCookies(header) {
  const out = {};
  for (const part of String(header ?? '').split(';')) {
    const i = part.indexOf('=');
    if (i > 0) out[part.slice(0, i).trim()] = part.slice(i + 1).trim();
  }
  return out;
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on('data', (c) => {
      size += c.length;
      if (size > BODY_LIMIT) {
        reject(new Error('body too large'));
        req.destroy();
        return;
      }
      chunks.push(c);
    });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}

function send(res, status, body, headers = {}) {
  res.writeHead(status, { 'Cache-Control': 'no-store', Pragma: 'no-cache', 'X-Content-Type-Options': 'nosniff', ...headers });
  res.end(body);
}

const sendJson = (res, status, obj, headers = {}) =>
  send(res, status, JSON.stringify(obj), { 'Content-Type': 'application/json; charset=utf-8', ...headers });

function page(res, status, title, bodyHtml, { script = '', headers = {} } = {}) {
  const nonce = randomBytes(16).toString('base64');
  const html = `<!doctype html><html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)}</title><style nonce="${nonce}">
body{font:15px/1.5 system-ui,sans-serif;margin:0;background:#f4f5f7;color:#1c1e21}
.mock{background:#b42318;color:#fff;padding:10px 16px;font-weight:700;letter-spacing:.03em}
main{max-width:520px;margin:32px auto;background:#fff;border-radius:10px;padding:24px;box-shadow:0 1px 6px #0002}
h1{font-size:20px;margin:0 0 12px}.muted{color:#5f6368;font-size:13px}code{background:#eef0f3;padding:1px 5px;border-radius:4px}
button,a.btn{display:inline-block;margin:6px 6px 0 0;padding:9px 14px;border:0;border-radius:6px;background:#1a56db;color:#fff;font:inherit;cursor:pointer;text-decoration:none}
button.sec,a.btn.sec{background:#e5e7eb;color:#111}button.warn{background:#b54708}input[type=email]{width:100%;padding:9px;font:inherit;box-sizing:border-box}
.box{border-left:4px solid #b54708;background:#fff7ed;padding:8px 12px;margin:12px 0;border-radius:4px}
</style></head><body><div class="mock">SSO MOCK &mdash; SIMULAÇÃO DE DESENVOLVIMENTO LOCAL &mdash; NÃO É AUTENTICAÇÃO REAL</div>
<main>${bodyHtml}</main>${script ? `<script nonce="${nonce}">${script}</script>` : ''}</body></html>`;
  send(res, status, html, {
    'Content-Type': 'text/html; charset=utf-8',
    // Sem form-action: o POST termina em 302 para o Olympus (outra origem) e o Chrome aplicaria form-action ao redirect.
    'Content-Security-Policy': `default-src 'none'; img-src https:; style-src 'nonce-${nonce}'; script-src 'nonce-${nonce}'; base-uri 'none'; frame-ancestors 'none'`,
    'Referrer-Policy': 'no-referrer',
    ...headers,
  });
}

// ---------------------------------------------------------------------------------------------------------------------
// Servidor
// ---------------------------------------------------------------------------------------------------------------------

/**
 * @param {ReturnType<typeof loadConfig>} cfg
 * @param {{log?: (msg: string) => void, now?: () => number}} [deps]
 */
export function createMockServer(cfg, { log = console.log, now = Date.now } = {}) {
  const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const jwk = publicKey.export({ format: 'jwk' });
  const kid = sha256b64url(`${jwk.n}.${jwk.e}`).slice(0, 16);
  const base = new URL(cfg.issuer).pathname.replace(/\/+$/, '');
  const pending = new Map(); // rid -> authorize request
  const codes = new Map(); // code -> authorization grant
  const tokens = new Map(); // access token -> {claims, exp}

  const sweep = () => {
    const t = now();
    for (const m of [pending, codes, tokens]) for (const [k, v] of m) if (v.exp <= t) m.delete(k);
  };

  const idLabel = LABEL[cfg.idp];
  /** Com domínio configurado a pessoa informa o e-mail (ou só a parte local); sem domínio vale o e-mail fixo do .env. */
  const normalizeEmail = (input) => {
    const v = String(input ?? '').trim().toLowerCase();
    return cfg.domain && v && !v.includes('@') ? `${v}@${cfg.domain}` : v;
  };
  const emailAllowed = (email) => EMAIL_RE.test(email) && (!cfg.domain || email.endsWith(`@${cfg.domain}`));
  const claimsFor = (email) => {
    const claims = {
      email,
      email_verified: cfg.emailVerified,
      name: email.split('@')[0],
      preferred_username: email,
      [MOCK_CLAIM]: cfg.idp === 'none' ? 'local' : cfg.idp,
    };
    if (cfg.hd) claims.hd = cfg.hd;
    return claims;
  };

  function validateAuthorize(q) {
    const get = (k) => q.get(k) ?? '';
    if (get('response_type') !== 'code') return 'response_type deve ser code';
    if (!get('client_id')) return 'client_id ausente';
    if (!get('code_challenge') || get('code_challenge_method') !== 'S256') return 'PKCE S256 é obrigatório (code_challenge/code_challenge_method)';
    if (!get('scope').split(/\s+/).includes('openid')) return 'scope deve incluir openid';
    let redirect;
    try {
      redirect = new URL(get('redirect_uri'));
    } catch {
      return 'redirect_uri inválida';
    }
    if (!['http:', 'https:'].includes(redirect.protocol) || !cfg.redirectHosts.includes(redirect.hostname.toLowerCase())) {
      return `redirect_uri fora do permitido (hosts: ${cfg.redirectHosts.join(', ')})`;
    }
    return null;
  }

  function redirectTo(res, target, extraHeaders = {}) {
    send(res, 302, '', { Location: target, ...extraHeaders });
  }

  function callbackUrl(entry, params) {
    const url = new URL(entry.redirectUri);
    for (const [k, v] of Object.entries(params)) url.searchParams.set(k, v);
    if (entry.state) url.searchParams.set('state', entry.state);
    return url.toString();
  }

  function issueCode(res, entry, email, how, extraHeaders = {}) {
    const code = randomBytes(24).toString('base64url');
    codes.set(code, { ...entry, email, idp: cfg.idp, how, exp: now() + CODE_TTL_MS });
    log(banner([
      'SSO MOCK  >>>  LOGIN SIMULADO (DESENVOLVIMENTO LOCAL)',
      `Usuário: ${clean(email)}`,
      `Modo: ${cfg.idp === 'none' ? 'login local' : `sessão ${idLabel}`} (${how === 'probe' ? 'sessão detectada pelo navegador' : how === 'manual' ? 'CONFIRMADA MANUALMENTE pelo usuário' : 'e-mail informado'})`,
      ...(cfg.domain ? [`Domínio permitido: @${cfg.domain} (e-mail digitado na tela do mock, NÃO verificado pelo provedor)`] : []),
      'Isto NÃO é uma autenticação real: o e-mail vem do .env / do formulário do mock.',
    ]));
    redirectTo(res, callbackUrl(entry, { code }), extraHeaders);
  }

  const gateCookie = (value, maxAge) =>
    `${GATE_COOKIE}=${value}; Path=${base}/gate; Max-Age=${maxAge}; HttpOnly; SameSite=Lax`;

  function authorize(res, url) {
    const error = validateAuthorize(url.searchParams);
    if (error) return page(res, 400, 'Requisição inválida', `<h1>Requisição inválida</h1><p>${esc(error)}</p>`);
    const q = url.searchParams;
    const rid = randomBytes(18).toString('base64url');
    pending.set(rid, {
      clientId: q.get('client_id'),
      redirectUri: q.get('redirect_uri'),
      state: q.get('state') ?? '',
      nonce: q.get('nonce') ?? '',
      scope: q.get('scope'),
      challenge: q.get('code_challenge'),
      exp: now() + REQUEST_TTL_MS,
    });
    log(`[mock-oidc] authorize recebido (client_id=${clean(q.get('client_id'))}, modo=${cfg.idp})`);
    if (cfg.idp === 'none') return loginPage(res, rid);
    return redirectTo(res, `${base}/gate?rid=${encodeURIComponent(rid)}`);
  }

  function loginPage(res, rid) {
    page(res, 200, 'Mock OIDC', `<h1>Entrar com o Mock OIDC</h1>
<p class="muted">Informe o e-mail de um usuário já cadastrado no Olympus.</p>
<form method="post" action="${base}/authorize/login"><input type="hidden" name="rid" value="${esc(rid)}">
${cfg.domain ? `<p class="muted">Só e-mails <code>@${esc(cfg.domain)}</code> (já cadastrados no Olympus).</p>` : ''}
<input type="${cfg.domain ? 'text' : 'email'}" name="email" required placeholder="usuario@${esc(cfg.domain || 'exemplo.com')}" value="${esc(cfg.email)}">
<button type="submit">Entrar</button> <a class="btn sec" href="${base}/cancel?rid=${encodeURIComponent(rid)}">Cancelar</a></form>`);
  }

  function gate(res, url, req) {
    const rid = url.searchParams.get('rid') ?? '';
    if (!pending.has(rid)) return page(res, 400, 'Expirado', '<h1>Pedido expirado</h1><p>Volte ao Olympus e clique no botão do SSO de novo.</p>');
    const sent = parseCookies(req.headers.cookie)[GATE_COOKIE] === cfg.idp;
    const manual = cfg.fallback === 'confirm';
    const ridJson = JSON.stringify(rid);
    const needEmail = Boolean(cfg.domain);
    const script = `(function(){
var rid=${ridJson},probe=${JSON.stringify(cfg.probeUrl)},sent=${sent},manual=${manual},base=${JSON.stringify(base)},
 domain=${JSON.stringify(cfg.domain)},needEmail=${needEmail},email='';
var $=function(i){return document.getElementById(i)};
function post(how){var f=document.createElement('form');f.method='post';f.action=base+'/gate/result';
[['rid',rid],['how',how],['email',email]].forEach(function(p){var i=document.createElement('input');i.type='hidden';i.name=p[0];i.value=p[1];f.appendChild(i)});
document.body.appendChild(f);f.submit();}
function check(){return new Promise(function(res){var u=new URL(probe);u.searchParams.set('_mock',String(Date.now()));
var img=new Image(),done=false,t=setTimeout(function(){fin(false)},7000);
function fin(v){if(done)return;done=true;clearTimeout(t);res(v)}
img.onload=function(){fin(true)};img.onerror=function(){fin(false)};img.referrerPolicy='no-referrer';img.src=u.toString();});}
function show(id){['s-check','s-login','s-retry'].forEach(function(x){$(x).hidden=(x!==id)})}
function run(){show('s-check');
 check().then(function(ok){
  if(ok){$('s-check').textContent='Sessão detectada. Entrando no Olympus...';post('probe');return;}
  if(!sent){show('s-login');setTimeout(function(){location.href=base+'/gate/login?rid='+encodeURIComponent(rid)},2500);return;}
  show('s-retry');
 });}
if($('b-confirm'))$('b-confirm').onclick=function(){post('manual')};
$('b-recheck').onclick=function(){location.reload()};
if(needEmail){
 show('none');
 var input=$('email');try{var saved=localStorage.getItem('mock_oidc_email');if(saved)input.value=saved}catch(e){}
 $('f-email').onsubmit=function(ev){ev.preventDefault();
  var v=input.value.trim().toLowerCase();if(v&&v.indexOf('@')<0)v+='@'+domain;
  if(!/^[^\\s@]+@[^\\s@]+$/.test(v)||v.slice(-(domain.length+1))!=='@'+domain){$('e-email').hidden=false;return;}
  $('e-email').hidden=true;email=v;try{localStorage.setItem('mock_oidc_email',v)}catch(e){}
  $('f-email').hidden=true;run();};
}else{run();}
})();`;
    const idName = esc(idLabel);
    const emailForm = needEmail
      ? `<form id="f-email"><p>Informe seu e-mail <code>@${esc(cfg.domain)}</code> (você precisa estar cadastrado no Olympus):</p>
<input id="email" type="text" autocomplete="username" required placeholder="usuario@${esc(cfg.domain)}" value="${esc(cfg.email)}">
<p id="e-email" class="box" hidden>Use um e-mail do domínio <b>@${esc(cfg.domain)}</b>.</p>
<button type="submit">Entrar</button></form>`
      : '';
    const identity = needEmail
      ? `Só e-mails <code>@${esc(cfg.domain)}</code> já cadastrados no Olympus entram (o Olympus recusa os demais). O e-mail é o que você digitou: a verificação é feita só pelo seu navegador e <b>não identifica quem está logado</b>.`
      : `Entrará no Olympus como <code>${esc(cfg.email)}</code> (definido em OLYMPUS_MOCK_OIDC_EMAIL). A verificação é feita só pelo seu navegador e não identifica quem está logado.`;
    page(res, 200, `Sessão ${idLabel}`, `<h1>Verificando sua sessão no ${idName}</h1>
${emailForm}
<p id="s-check"${needEmail ? ' hidden' : ''}>Verificando, no seu navegador, se há uma sessão ativa no ${idName}...</p>
<div id="s-login" hidden><div class="box"><b>Sessão do ${idName} não detectada.</b><br>
Você será enviado à tela de login do ${idName}. Depois de entrar, <b>volte ao Olympus e clique no botão do SSO de novo</b>: na segunda tentativa a sessão será reconhecida.</div>
<a class="btn" href="${base}/gate/login?rid=${encodeURIComponent(rid)}">Ir para o login do ${idName} agora</a></div>
<div id="s-retry" hidden><div class="box"><b>Ainda não foi possível confirmar a sessão do ${idName}.</b><br>
O navegador pode estar bloqueando a verificação (cookies de terceiros) ou você ainda não entrou.</div>
<button id="b-recheck" type="button">Verificar de novo</button>
<a class="btn sec" href="${base}/gate/login?rid=${encodeURIComponent(rid)}">Abrir login do ${idName}</a>
${manual ? `<button id="b-confirm" class="warn" type="button">Já estou logado no ${idName} (confirmar manualmente)</button>` : '<p class="muted">Confirmação manual desligada (OLYMPUS_MOCK_OIDC_SESSION_FALLBACK=deny).</p>'}</div>
<p class="muted">${identity}</p>
<p><a href="${base}/cancel?rid=${encodeURIComponent(rid)}">Cancelar</a></p>`, { script });
  }

  async function handle(req, res) {
    sweep();
    const url = new URL(req.url, 'http://mock-oidc');
    const path = url.pathname;
    const method = req.method;

    if (method === 'GET' && path === '/isalive') return send(res, 200, 'ok', { 'Content-Type': 'text/plain' });

    if (method === 'GET' && path === `${base}/.well-known/openid-configuration`) {
      return sendJson(res, 200, {
        issuer: cfg.issuer,
        authorization_endpoint: `${cfg.issuer}/authorize`,
        token_endpoint: `${cfg.issuer}/token`,
        userinfo_endpoint: `${cfg.issuer}/userinfo`,
        jwks_uri: `${cfg.issuer}/jwks`,
        response_types_supported: ['code'],
        subject_types_supported: ['public'],
        id_token_signing_alg_values_supported: ['RS256'],
        scopes_supported: ['openid', 'email', 'profile'],
        token_endpoint_auth_methods_supported: ['client_secret_basic', 'client_secret_post', 'none'],
        code_challenge_methods_supported: ['S256'],
        claims_supported: ['sub', 'iss', 'aud', 'exp', 'iat', 'nonce', 'email', 'email_verified', 'name', 'preferred_username', 'hd', MOCK_CLAIM],
      });
    }
    if (method === 'GET' && path === `${base}/jwks`) {
      return sendJson(res, 200, { keys: [{ ...jwk, kid, use: 'sig', alg: 'RS256' }] });
    }
    if (method === 'GET' && path === `${base}/authorize`) return authorize(res, url);
    if (method === 'GET' && path === `${base}/gate` && cfg.idp !== 'none') return gate(res, url, req);

    if (method === 'GET' && path === `${base}/gate/login` && cfg.idp !== 'none') {
      const rid = url.searchParams.get('rid') ?? '';
      if (!pending.has(rid) || !cfg.loginUrl) return page(res, 400, 'Expirado', '<h1>Pedido expirado</h1><p>Volte ao Olympus e clique no botão do SSO de novo.</p>');
      log(`[mock-oidc] sessão ${idLabel} não detectada: enviando o navegador ao login real (${new URL(cfg.loginUrl).origin}). Tente o SSO de novo depois de entrar.`);
      return redirectTo(res, cfg.loginUrl, { 'Set-Cookie': gateCookie(cfg.idp, 1800) });
    }

    if (method === 'GET' && path === `${base}/cancel`) {
      const entry = pending.get(url.searchParams.get('rid') ?? '');
      if (!entry) return page(res, 400, 'Expirado', '<h1>Pedido expirado</h1>');
      return redirectTo(res, callbackUrl(entry, { error: 'access_denied' }));
    }

    if (method === 'POST' && path === `${base}/authorize/login`) {
      const form = new URLSearchParams(await readBody(req));
      const entry = cfg.idp === 'none' ? pending.get(form.get('rid') ?? '') : null;
      const email = normalizeEmail(form.get('email'));
      if (!entry) return page(res, 400, 'Expirado', '<h1>Pedido expirado</h1><p>Volte ao Olympus e tente de novo.</p>');
      if (!emailAllowed(email)) return loginPage(res, form.get('rid'));
      pending.delete(form.get('rid'));
      return issueCode(res, entry, email, 'form');
    }

    if (method === 'POST' && path === `${base}/gate/result`) {
      const form = new URLSearchParams(await readBody(req));
      const rid = form.get('rid') ?? '';
      const how = form.get('how') ?? '';
      const entry = cfg.idp === 'none' ? null : pending.get(rid);
      if (!entry) return page(res, 400, 'Expirado', '<h1>Pedido expirado</h1><p>Volte ao Olympus e clique no botão do SSO de novo.</p>');
      const sent = parseCookies(req.headers.cookie)[GATE_COOKIE] === cfg.idp;
      if (how === 'manual' && !(cfg.fallback === 'confirm' && sent)) {
        return page(res, 403, 'Não permitido', `<h1>Confirmação manual não permitida</h1><p>Ela só vale na segunda tentativa (depois de ser enviado ao login do ${esc(idLabel)}) e com OLYMPUS_MOCK_OIDC_SESSION_FALLBACK=confirm.</p>`);
      }
      if (how !== 'manual' && how !== 'probe') return page(res, 400, 'Requisição inválida', '<h1>Requisição inválida</h1>');
      const email = cfg.domain ? normalizeEmail(form.get('email')) : cfg.email;
      if (!emailAllowed(email)) {
        return page(res, 400, 'E-mail não permitido', `<h1>E-mail não permitido</h1><p>Use um e-mail <code>@${esc(cfg.domain)}</code>. Volte ao Olympus e tente de novo.</p>`);
      }
      pending.delete(rid);
      return issueCode(res, entry, email, how, { 'Set-Cookie': gateCookie('', 0) });
    }

    if (method === 'POST' && path === `${base}/token`) return token(req, res);
    if ((method === 'GET' || method === 'POST') && path === `${base}/userinfo`) return userinfo(req, res);

    return send(res, 404, 'not found', { 'Content-Type': 'text/plain' });
  }

  function oauthError(res, status, error, description) {
    sendJson(res, status, { error, error_description: description });
  }

  async function token(req, res) {
    const form = new URLSearchParams(await readBody(req));
    if (form.get('grant_type') !== 'authorization_code') return oauthError(res, 400, 'unsupported_grant_type', 'apenas authorization_code');
    let clientId = form.get('client_id') ?? '';
    const basic = /^Basic (.+)$/i.exec(req.headers.authorization ?? '');
    if (basic) clientId = decodeURIComponent(Buffer.from(basic[1], 'base64').toString('utf8').split(':')[0]);
    const grant = codes.get(form.get('code') ?? '');
    codes.delete(form.get('code') ?? ''); // uso único, mesmo em caso de falha
    if (!grant) return oauthError(res, 400, 'invalid_grant', 'code inválido, expirado ou já usado');
    if (clientId && clientId !== grant.clientId) return oauthError(res, 400, 'invalid_grant', 'client_id diferente do authorize');
    if (form.get('redirect_uri') !== grant.redirectUri) return oauthError(res, 400, 'invalid_grant', 'redirect_uri diferente do authorize');
    if (sha256b64url(form.get('code_verifier') ?? '') !== grant.challenge) return oauthError(res, 400, 'invalid_grant', 'code_verifier não confere (PKCE)');

    const claims = claimsFor(grant.email);
    const sub = `mock:${grant.idp}:${grant.email}`;
    const iat = Math.floor(now() / 1000);
    const idPayload = { iss: cfg.issuer, sub, aud: grant.clientId, iat, exp: iat + TOKEN_TTL_S, auth_time: iat, ...claims };
    if (grant.nonce) idPayload.nonce = grant.nonce;
    const head = b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT', kid }));
    const body = b64url(JSON.stringify(idPayload));
    const signature = b64url(rsaSign('RSA-SHA256', Buffer.from(`${head}.${body}`), privateKey));
    const access = randomBytes(24).toString('base64url');
    tokens.set(access, { claims: { sub, ...claims }, exp: now() + TOKEN_TTL_S * 1000 });
    log(`[mock-oidc] SSO MOCK: token emitido para ${clean(grant.email)} (client_id=${clean(grant.clientId)})`);
    return sendJson(res, 200, {
      access_token: access,
      token_type: 'Bearer',
      expires_in: TOKEN_TTL_S,
      scope: grant.scope,
      id_token: `${head}.${body}.${signature}`,
    });
  }

  function userinfo(req, res) {
    const m = /^Bearer (.+)$/i.exec(req.headers.authorization ?? '');
    const entry = m ? tokens.get(m[1]) : null;
    if (!entry) return send(res, 401, '', { 'WWW-Authenticate': 'Bearer error="invalid_token"' });
    return sendJson(res, 200, entry.claims);
  }

  return http.createServer((req, res) => {
    handle(req, res).catch((err) => {
      log(`[mock-oidc] erro: ${clean(err.message)}`);
      if (!res.headersSent) send(res, 400, 'bad request', { 'Content-Type': 'text/plain' });
    });
  });
}

// ---------------------------------------------------------------------------------------------------------------------

function main() {
  let cfg;
  try {
    cfg = loadConfig();
  } catch (err) {
    console.error(err.message);
    process.exit(1);
  }
  createMockServer(cfg).listen(cfg.port, '0.0.0.0', () => {
    console.log(banner([
      'SSO MOCK ATIVO  (SOMENTE DESENVOLVIMENTO LOCAL)',
      `Issuer: ${cfg.issuer}`,
      `Modo: ${cfg.idp}${cfg.idp === 'none' ? '' : `  |  ${cfg.domain ? `domínio: @${cfg.domain}` : `e-mail: ${cfg.email}`}  |  confirmação manual: ${cfg.fallback}`}`,
      'Nunca exponha este serviço fora da sua máquina.',
    ]));
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) main();
