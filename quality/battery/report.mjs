// Self-contained HTML report (no external assets) for the quality + security battery.
import { SEV, sevRank } from "./lib.mjs";

const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

const STATUS = {
  PASS: { label: "Aprovado", cls: "pass" },
  WARN: { label: "Atenção", cls: "warn" },
  FAIL: { label: "Reprovado", cls: "fail" },
  ERROR: { label: "Erro de execução", cls: "fail" },
  NOT_RUN: { label: "Não executado", cls: "skip" },
  BLOCKED: { label: "Bloqueado pelo CrowdStrike (ignorado por decisão do usuário)", cls: "blocked" },
};
const badge = (s) => `<span class="badge ${STATUS[s]?.cls || "skip"}">${esc(STATUS[s]?.label || s)}</span>`;
const sevBadge = (s) => `<span class="sev ${String(s).toLowerCase()}">${esc(s)}</span>`;

/** Problems = checks that ran and need attention (FAIL / WARN / ERROR). NOT_RUN and BLOCKED are never problems. */
export const isProblem = (r) => ["FAIL", "WARN", "ERROR"].includes(r.status);

export function buildModulePrompt(name, results, modulePath, hints = []) {
  const mine = results.filter((r) => r.group === `Módulo ${name}` && isProblem(r));
  if (!mine.length) return "";
  const lines = [];
  lines.push(`Você está mantendo o módulo "${name}" da plataforma Olympus (${modulePath}).`);
  lines.push("Uma bateria de qualidade e segurança encontrou os problemas abaixo. Corrija TODOS, sem remendos pontuais (corrija a regra/causa, não o caso isolado), rode os testes do módulo (mvn -B verify; npm audit/lint/test no frontend, se existir) e me devolva um resumo do que mudou.");
  lines.push("");
  lines.push("Regras do contrato de módulo Olympus que devem continuar valendo:");
  lines.push("- O módulo tem o PRÓPRIO banco Postgres (no compose do módulo, rede privada, Flyway) e nunca cria tabelas em olympus_auth/olympus_registry/olympus_core.");
  lines.push("- Dados de negócio são escopados por tenant via olympus-module-sdk (TenantScopedEntity); nenhum tenant pode ver dados de outro. Root ignora permissões, mas não o isolamento de tenant.");
  lines.push("- Todo endpoint protegido usa @RequiresPermission com permissões KEY_* declaradas no /.well-known/module-manifest.");
  lines.push("- O compose principal NÃO publica porta no host (só docker-compose.debug.yml); o módulo entra na rede externa olympus-net e só é acessível pelo gateway.");
  lines.push("- Nenhuma credencial/segredo no código, compose ou histórico git; segredos só via variáveis de ambiente.");
  lines.push("");
  lines.push("Problemas encontrados:");
  for (const r of mine) {
    lines.push("");
    lines.push(`## ${r.title} — ${r.summary}`);
    const sorted = [...r.findings].sort((a, b) => sevRank(a.severity) - sevRank(b.severity));
    for (const f of sorted.slice(0, 40)) {
      lines.push(`- [${f.severity}] ${f.title}${f.location ? ` — ${f.location}` : ""}${f.detail ? ` (${f.detail})` : ""}${f.fix ? ` [corrigido em: ${f.fix}]` : ""}`);
    }
    if (sorted.length > 40) lines.push(`- … e mais ${sorted.length - 40} achado(s) do mesmo tipo (rode a verificação para a lista completa).`);
    if (!sorted.length) lines.push("- (falha de execução da ferramenta; reproduza com o comando: " + r.howTo + ")");
  }
  if (mine.some((r) => r.id.endsWith("-osv-maven"))) {
    lines.push("");
    lines.push("## Como corrigir as dependências Java");
    lines.push("- Sobrescreva as versões gerenciadas pelo Spring Boot no pom do módulo, exatamente como templates/module/pom.xml da plataforma: propriedades tomcat.version, netty.version, jackson-bom.version, postgresql.version e log4j2.version, e bcprov-jdk18on em dependencyManagement (usando os valores do template).");
    lines.push("- Os avisos do Spring Framework 6.2.x sem correção na linha 6.2 só podem ser aceitos com evidência de que o código afetado não é usado (ex.: XsltView, SSE com fragmentos, RouterFunction), registrada no módulo com data de expiração.");
  }
  if (hints.length) {
    lines.push("");
    lines.push("## Diagnóstico já verificado pela bateria");
    for (const h of hints) lines.push(`- ${h}`);
  }
  return lines.join("\n");
}

function findingsTable(findings) {
  if (!findings.length) return "";
  const sorted = [...findings].sort((a, b) => sevRank(a.severity) - sevRank(b.severity));
  const shown = sorted.slice(0, 200);
  const rows = shown.map((f) => `<tr><td>${sevBadge(f.severity)}</td><td>${esc(f.title)}${f.detail ? `<div class="muted">${esc(f.detail)}</div>` : ""}${f.fix ? `<div class="muted">Corrigido em: ${esc(f.fix)}</div>` : ""}</td><td><code>${esc(f.location)}</code></td></tr>`).join("");
  return `<table class="t"><thead><tr><th>Severidade</th><th>Achado</th><th>Local</th></tr></thead><tbody>${rows}</tbody></table>${sorted.length > 200 ? `<p class="muted">Mostrando 200 de ${sorted.length}. Lista completa no log/relatório da ferramenta.</p>` : ""}`;
}

function extraTables(tables) {
  return (tables || []).map((t) => `<h4>${esc(t.title)}</h4><table class="t"><thead><tr>${t.head.map((h) => `<th>${esc(h)}</th>`).join("")}</tr></thead><tbody>${t.rows.map((r) => `<tr>${r.map((c) => `<td>${esc(c)}</td>`).join("")}</tr>`).join("")}</tbody></table>`).join("");
}

function checkBlock(r) {
  const counts = SEV.filter((s) => r.counts?.[s]).map((s) => `${sevBadge(s)} ${r.counts[s]}`).join(" ");
  const open = isProblem(r) ? " open" : "";
  const notes = (r.notes || []).map((n) => `<p class="note">${esc(n)}</p>`).join("");
  const how = r.howTo ? `<h4>${r.status === "PASS" ? "Como reproduzir" : "Comando para rodar por conta própria"}</h4><pre>${esc(r.howTo)}</pre>` : "";
  const log = r.log ? `<p class="muted">Log: <code>quality/reports/battery/${esc(r.log)}</code> · ${(r.durationMs / 1000).toFixed(1)} s</p>` : "";
  return `<details${open} id="c-${esc(r.id)}"><summary><span class="ttl">${esc(r.title)}</span> ${badge(r.status)} <span class="muted tool">${esc(r.tool)}</span> <span class="cnt">${counts}</span></summary>
<div class="body"><p>${esc(r.summary)}</p>${notes}${extraTables(r.tables)}${findingsTable(r.findings || [])}${how}${log}</div></details>`;
}

function compareSection(cur, prev) {
  if (!prev) return "";
  const prevById = new Map(prev.results.map((r) => [r.id, r]));
  const rows = cur.results.map((r) => {
    const p = prevById.get(r.id);
    const total = (x) => (x ? Object.values(x.counts || {}).reduce((a, b) => a + b, 0) : "—");
    const change = !p ? "novo" : p.status === r.status && total(p) === total(r) ? "=" : isProblem(p) && !isProblem(r) ? "✔ corrigido" : !isProblem(p) && isProblem(r) ? "✖ regrediu" : "alterado";
    return `<tr><td>${esc(r.title)}</td><td>${p ? badge(p.status) : "—"}</td><td>${total(p)}</td><td>${badge(r.status)}</td><td>${total(r)}</td><td>${esc(change)}</td></tr>`;
  }).join("");
  const probs = (x) => x.results.filter(isProblem).length;
  const fnd = (x) => x.results.reduce((a, r) => a + (isProblem(r) ? (r.findings || []).length : 0), 0);
  return `<section><h2>Comparação ${esc(prev.label)} → ${esc(cur.label)}</h2>
<p>Verificações com problema: <b>${probs(prev)}</b> → <b>${probs(cur)}</b> · achados totais: <b>${fnd(prev)}</b> → <b>${fnd(cur)}</b></p>
<table class="t"><thead><tr><th>Verificação</th><th>${esc(prev.label)}</th><th>achados</th><th>${esc(cur.label)}</th><th>achados</th><th>Mudança</th></tr></thead><tbody>${rows}</tbody></table></section>`;
}

function preFixesSection(data) {
  const pf = data.preFixes || [];
  if (!pf.length) return "";
  return `<section><h2>Defeitos encontrados nos próprios scripts durante a montagem da bateria</h2><p class="muted">Corrigidos antes da execução oficial; registrados aqui por transparência.</p><ul>${pf.map((x) => `<li><b>${esc(x.title)}</b> — ${esc(x.detail)}</li>`).join("")}</ul></section>`;
}

export function renderReport(data, prev = null) {
  const { results } = data;
  const by = (s) => results.filter((r) => r.status === s).length;
  const problems = results.filter(isProblem);
  const groups = [...new Set(results.map((r) => r.group))];
  const totalFindings = results.reduce((a, r) => a + (isProblem(r) ? (r.findings || []).length : 0), 0);
  const sevTotals = Object.fromEntries(SEV.map((s) => [s, results.reduce((a, r) => a + (isProblem(r) ? r.counts?.[s] || 0 : 0), 0)]));

  const summaryRows = results.map((r) => `<tr><td><a href="#c-${esc(r.id)}">${esc(r.title)}</a><div class="muted">${esc(r.group)}</div></td><td>${badge(r.status)}</td><td>${esc(r.summary)}</td></tr>`).join("");

  const sections = groups.map((g) => `<section><h2>${esc(g)}</h2>${results.filter((r) => r.group === g).map(checkBlock).join("")}</section>`).join("");

  const notRun = results.filter((r) => r.status === "NOT_RUN" || r.status === "BLOCKED");
  const notRunSection = notRun.length ? `<section><h2>Não executados neste ambiente</h2><p class="muted">Estes itens <b>não contam como falha</b>. Rode-os na sua máquina com os comandos abaixo.</p>
<table class="t"><thead><tr><th>Verificação</th><th>Situação</th><th>Motivo</th><th>Comando</th></tr></thead><tbody>${notRun.map((r) => `<tr><td>${esc(r.title)}</td><td>${badge(r.status)}</td><td>${esc(r.summary)}</td><td><pre>${esc(r.howTo || "")}</pre></td></tr>`).join("")}</tbody></table></section>` : "";

  const modPrompts = (data.modules || []).map((m) => ({ m, prompt: buildModulePrompt(m.name, results, m.path, (data.moduleHints || {})[m.name] || []) }));
  const modulesSection = data.modules?.length ? `<section><h2>Módulos validados</h2>
${(data.skippedModules || []).length ? `<p class="note">Módulos <b>não validados</b> por estarem inativos: ${data.skippedModules.map((m) => `<code>${esc(m.name)}</code> (${esc(m.reason)})`).join("; ")}. Para validá-los mesmo assim: <code>--all-modules</code>.</p>` : ""}
<p class="muted">Análise estática do código-fonte (copiado para uma pasta temporária; nada é alterado nos repositórios dos módulos), regras do contrato Olympus e, para módulos ativos, testes pelo gateway com a stack em execução.</p>
<table class="t"><thead><tr><th>Módulo</th><th>Registro na stack</th><th>Caminho</th><th>Commit</th><th>Problemas</th></tr></thead><tbody>${data.modules.map((m) => {
    const rs = results.filter((r) => r.group === `Módulo ${m.name}`);
    return `<tr><td>${esc(m.name)}</td><td>${m.registry ? `${esc(m.registry.key)} v${esc(m.registry.version)} — ${esc(m.registry.health)}` : "—"}</td><td><code>${esc(m.path)}</code></td><td>${esc(m.commit || "sem git")}</td><td>${rs.filter(isProblem).length} de ${rs.length} verificações</td></tr>`;
  }).join("")}</tbody></table>
${modPrompts.map(({ m, prompt }) => `<h3>Prompt para o chat do módulo “${esc(m.name)}”</h3>${prompt ? `<button onclick="navigator.clipboard.writeText(document.getElementById('p-${esc(m.name)}').textContent)">Copiar prompt</button><pre id="p-${esc(m.name)}" class="prompt">${esc(prompt)}</pre>` : `<p class="note ok">Nenhum problema encontrado neste módulo — nenhum prompt necessário.</p>`}`).join("")}</section>` : "";

  return `<!doctype html><html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Olympus — Relatório de Qualidade e Segurança (${esc(data.label)})</title><style>
:root{--bg:#f6f7f9;--card:#fff;--fg:#1b2430;--muted:#66717f;--line:#e2e6ec;--pass:#1f9d55;--warn:#d98e04;--fail:#d64545;--skip:#7b8794;--blocked:#6f4bd8}
*{box-sizing:border-box}body{margin:0;font:14px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;background:var(--bg);color:var(--fg)}
header{background:#14213d;color:#fff;padding:28px 32px}header h1{margin:0 0 6px;font-size:24px}header p{margin:0;opacity:.8}
main{max-width:1200px;margin:0 auto;padding:24px 20px 60px}section{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:18px 22px;margin:18px 0}
h2{margin:0 0 12px;font-size:18px}h3{margin:18px 0 8px}h4{margin:14px 0 6px;font-size:13px;color:var(--muted);text-transform:uppercase;letter-spacing:.04em}
.cards{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:12px}.card{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:14px}.card b{font-size:26px;display:block}
.card.pass b{color:var(--pass)}.card.warn b{color:var(--warn)}.card.fail b{color:var(--fail)}.card.skip b{color:var(--skip)}.card.blocked b{color:var(--blocked)}
.badge{display:inline-block;padding:1px 9px;border-radius:99px;font-size:12px;font-weight:600;color:#fff;vertical-align:middle}
.badge.pass{background:var(--pass)}.badge.warn{background:var(--warn)}.badge.fail{background:var(--fail)}.badge.skip{background:var(--skip)}.badge.blocked{background:var(--blocked)}
.sev{display:inline-block;min-width:68px;text-align:center;padding:0 6px;border-radius:4px;font-size:11px;font-weight:700;color:#fff;background:var(--skip)}
.sev.critical{background:#8b0000}.sev.high{background:var(--fail)}.sev.medium{background:var(--warn)}.sev.low{background:#3b82c4}.sev.info{background:var(--skip)}
table.t{width:100%;border-collapse:collapse;margin:8px 0}table.t th,table.t td{border-bottom:1px solid var(--line);padding:6px 8px;text-align:left;vertical-align:top}table.t th{font-size:12px;color:var(--muted)}
details{border:1px solid var(--line);border-radius:8px;margin:8px 0;background:#fff}summary{cursor:pointer;padding:9px 12px;display:flex;gap:10px;align-items:center;flex-wrap:wrap}summary .ttl{font-weight:600}.cnt{margin-left:auto}
.body{padding:2px 14px 12px;border-top:1px solid var(--line)}.muted{color:var(--muted);font-size:12px}.note{background:#fff8e1;border-left:3px solid var(--warn);padding:6px 10px;margin:8px 0}.note.ok{background:#e8f6ee;border-color:var(--pass)}
pre{background:#0f172a;color:#e2e8f0;padding:10px 12px;border-radius:6px;overflow:auto;white-space:pre-wrap;margin:6px 0}pre.prompt{max-height:420px}code{font-size:12px;word-break:break-all}
button{background:#14213d;color:#fff;border:0;border-radius:6px;padding:6px 12px;cursor:pointer}a{color:#2456c9}
</style></head><body><header><h1>Olympus — Relatório de Qualidade e Segurança (${esc(data.label)})</h1>
<p>Execução em ${esc(new Date(data.startedAt).toLocaleString("pt-BR"))} · commit ${esc(data.environment.gitCommit)}${data.environment.gitDirty ? " (com alterações locais)" : ""} · ${esc(data.environment.platform)} · motor: ${esc(data.engine)}</p></header><main>
<section><h2>Resumo executivo</h2><div class="cards">
<div class="card pass"><b>${by("PASS")}</b>aprovadas</div><div class="card warn"><b>${by("WARN")}</b>com atenção</div><div class="card fail"><b>${by("FAIL") + by("ERROR")}</b>reprovadas / erro</div>
<div class="card skip"><b>${by("NOT_RUN")}</b>não executadas</div><div class="card blocked"><b>${by("BLOCKED")}</b>bloqueadas (CrowdStrike)</div></div>
<p>${problems.length ? `<b>${problems.length}</b> verificação(ões) com problema, <b>${totalFindings}</b> achado(s): ${SEV.filter((s) => sevTotals[s]).map((s) => `${sevBadge(s)} ${sevTotals[s]}`).join(" ") || "—"}.` : "<b>Nenhum problema encontrado</b> nas verificações executadas."}</p>
<p class="muted">Itens “não executados” e “bloqueados” <b>não são falhas</b>: ficam listados com o comando para você rodar. Bloqueios do CrowdStrike (ex.: binário <code>trivy</code> recebendo SIGKILL/137) foram ignorados por decisão do usuário e nenhuma tentativa de contorno foi feita.</p></section>
<section><h2>Todas as verificações</h2><table class="t"><thead><tr><th>Verificação</th><th>Status</th><th>Resultado</th></tr></thead><tbody>${summaryRows}</tbody></table></section>
${compareSection(data, prev)}${preFixesSection(data)}${modulesSection}${sections}${notRunSection}
<section><h2>Ambiente e limitações</h2><ul>
<li>Docker ${data.environment.dockerAvailable ? "disponível" : "<b>indisponível</b> neste ambiente (permission denied no docker.sock): scanners em container (SonarQube, ZAP, Trivy, Dependency-Check, build com SECURITY_SCAN, hardening de containers) não rodaram aqui"}.</li>
<li>Sem acesso a semgrep.dev, nvd.nist.gov e api.osv.dev: regras do Semgrep vêm do repositório semgrep/semgrep-rules e a análise de dependências usa a base OSV offline (GCS) no lugar do OWASP Dependency-Check.</li>
<li>Credenciais de scan: lidas de <code>quality/security/runtime/.env</code> (gitignored) apenas para os testes autenticados na stack em execução; nunca são impressas, gravadas em log ou incluídas neste relatório.</li>
${data.environment.gitDirty ? "<li>A árvore de trabalho tinha <b>alterações não commitadas</b> durante a execução: o relatório reflete esse estado (inclui trabalho em andamento).</li>" : ""}${(data.runtimeNotes || []).map((n) => `<li>${esc(n)}</li>`).join("")}</ul></section>
</main></body></html>`;
}
