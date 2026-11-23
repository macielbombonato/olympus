// Check definitions for the quality + security battery. Each check returns
//   { status: PASS|WARN|FAIL|ERROR|NOT_RUN|BLOCKED, summary, findings[], metrics{}, tables[], notes[] }
// Findings: { severity: CRITICAL|HIGH|MEDIUM|LOW|INFO, title, location, detail }.
import { execFileSync, spawn } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { basename, dirname, isAbsolute, join } from "node:path";
import {
  ROOT, REPORTS, TOOLS, countBySeverity, exec, gatewayLogin, have, normSeverity, readJson, rel, scanCreds, verdict, walkAll,
} from "./lib.mjs";

const SEMGREP_HOME = { HOME: join(TOOLS, "home") };
const text = (p) => (existsSync(p) ? readFileSync(p, "utf8") : "");

// ---------------------------------------------------------------------------------------------------------
// Parsers
// ---------------------------------------------------------------------------------------------------------
const attr = (s, name) => {
  const start = s.indexOf(`${name}="`);
  if (start < 0) return "";
  const from = start + name.length + 2;
  return s.slice(from, s.indexOf('"', from));
};

/** Surefire + JaCoCo + Checkstyle numbers for a Maven tree. */
function parseJava(dir) {
  const suites = walkAll(dir, (p) => /target\/surefire-reports\/TEST-.*\.xml$/.test(p));
  const t = { tests: 0, failures: 0, errors: 0, skipped: 0 };
  const failing = [];
  for (const f of suites) {
    const head = text(f).slice(0, 4000);
    const m = /<testsuite\b[^>]*>/.exec(head);
    if (!m) continue;
    const n = (k) => Number(attr(m[0], k) || 0);
    t.tests += n("tests"); t.failures += n("failures"); t.errors += n("errors"); t.skipped += n("skipped");
    if (n("failures") + n("errors") > 0) failing.push(attr(m[0], "name"));
  }
  const cov = [];
  for (const csv of walkAll(dir, (p) => /target\/site\/jacoco\/jacoco\.csv$/.test(p))) {
    const module = basename(dirname(dirname(dirname(dirname(csv)))));
    let lm = 0, lc = 0, bm = 0, bc = 0;
    for (const line of text(csv).trim().split("\n").slice(1)) {
      const c = line.split(",");
      bm += +c[5]; bc += +c[6]; lm += +c[7]; lc += +c[8];
    }
    cov.push({
      module,
      line: lm + lc ? (100 * lc) / (lm + lc) : 100,
      branch: bm + bc ? (100 * bc) / (bm + bc) : 100,
      lines: `${lc}/${lm + lc}`, branches: `${bc}/${bm + bc}`,
    });
  }
  const style = [];
  for (const f of walkAll(dir, (p) => /target\/checkstyle-result\.xml$/.test(p))) {
    let file = "";
    for (const line of text(f).split("\n")) {
      const fm = /<file name="([^"]+)"/.exec(line);
      if (fm) file = fm[1];
      const em = /<error line="(\d+)"[^>]*severity="(\w+)" message="([^"]*)" source="([^"]*)"/.exec(line);
      if (em) style.push({ severity: em[2] === "error" ? "MEDIUM" : "LOW", title: `${em[4].split(".").pop()}: ${em[3]}`, location: `${rel(file, dir)}:${em[1]}` });
    }
  }
  return { totals: t, failing, cov, style };
}

function semgrepFindings(report, base) {
  const data = readJson(report, null);
  if (!data) return null;
  return (data.results || []).map((r) => ({
    severity: normSeverity(r.extra?.severity === "INFO" ? "LOW" : r.extra?.severity),
    title: String(r.check_id).split(".").pop(),
    location: `${rel(isAbsolute(r.path) ? r.path : join(base, r.path), base)}:${r.start?.line}`,
    detail: (r.extra?.message || "").replace(/\s+/g, " ").slice(0, 400),
    ruleId: r.check_id,
  }));
}

function gitleaksFindings(report) {
  const data = readJson(report, null);
  if (!Array.isArray(data)) return null;
  return data.map((r) => ({
    severity: "HIGH",
    title: `${r.RuleID} (segredo possível)`,
    location: `${r.File}:${r.StartLine}${r.Commit ? ` @${String(r.Commit).slice(0, 8)}` : ""}`,
    detail: String(r.Description || ""),
  }));
}

function osvFindings(report) {
  const data = readJson(report, null);
  if (!data) return null;
  const out = [];
  let packages = 0;
  for (const res of data.results || []) {
    for (const p of res.packages || []) {
      packages += 1;
      for (const v of p.vulnerabilities || []) {
        const groupSev = (p.groups || []).find((g) => (g.ids || []).includes(v.id))?.max_severity;
        const score = Number(groupSev);
        const dbSev = v.database_specific?.severity;
        const severity = dbSev ? normSeverity(dbSev) : score >= 9 ? "CRITICAL" : score >= 7 ? "HIGH" : score >= 4 ? "MEDIUM" : "MEDIUM";
        out.push({
          severity,
          title: `${p.package.name}@${p.package.version} — ${v.id}`,
          location: rel(res.source?.path || "", ROOT),
          detail: (v.summary || "").slice(0, 300),
          fix: (v.affected || []).flatMap((a) => (a.ranges || []).flatMap((r) => (r.events || []).filter((e) => e.fixed).map((e) => e.fixed))).slice(0, 3).join(", "),
        });
      }
    }
  }
  return { findings: out, packages };
}

// ---------------------------------------------------------------------------------------------------------
// Helpers shared by checks
// ---------------------------------------------------------------------------------------------------------
async function snapshotTree(ctx) {
  const dest = join(ctx.work, "tree");
  rmSync(dest, { recursive: true, force: true });
  mkdirSync(dest, { recursive: true });
  const r = await exec(`git ls-files -z -co --exclude-standard | tar --null -cf - -T - 2>/dev/null | tar -xf - -C "${dest}"`, { cwd: ROOT });
  return r.code === 0 ? dest : null;
}

const blocked = (r) => (r.code === 137 || r.signal === "SIGKILL") && !r.timedOut && r.out.trim().split("\n").length <= 4;
const notRun = (reason, extra = {}) => ({ status: "NOT_RUN", summary: reason, ...extra });

// ---------------------------------------------------------------------------------------------------------
// Check factories (same check for the platform and for each module)
// ---------------------------------------------------------------------------------------------------------
function gitleaksChecks(scope) {
  const { id, label, srcDir, gitDir } = scope;
  const gitMode = {
    id: `${id}-gitleaks-history`, group: scope.group, title: `Segredos no histórico git — ${label}`, tool: "Gitleaks",
    howTo: `docker run --rm -v "$PWD:/repo:ro" zricethezav/gitleaks:v8.30.1 git /repo --config /repo/quality/security/config/gitleaks.toml --redact`,
    async run(ctx) {
      if (!gitDir) return notRun("Sem repositório git (histórico inexistente).");
      const out = join(ctx.work, `${id}-gl-git.json`);
      rmSync(out, { force: true });
      const r = await exec(`gitleaks git "${gitDir}" --config "${ROOT}/quality/security/config/gitleaks.toml" --report-format json --report-path "${out}" --redact --no-banner --exit-code 0`, { logFile: ctx.log(`${id}-gitleaks-history`) });
      const f = gitleaksFindings(out);
      if (!f) return { status: "ERROR", summary: `Gitleaks não gerou relatório (exit ${r.code}).` };
      return { status: verdict(f), summary: `${f.length} possível(is) segredo(s) no histórico.`, findings: f };
    },
  };
  const tree = {
    id: `${id}-gitleaks-tree`, group: scope.group, title: `Segredos na árvore de trabalho — ${label}`, tool: "Gitleaks",
    howTo: `GITLEAKS_MODE=dir quality/security/scan-secrets.sh`,
    async run(ctx) {
      const out = join(ctx.work, `${id}-gl-tree.json`);
      rmSync(out, { force: true });
      let dir = srcDir;
      if (scope.snapshot) {
        dir = await snapshotTree(ctx);
        if (!dir) return { status: "ERROR", summary: "Falha ao copiar a árvore (git ls-files)." };
      }
      const r = await exec(`gitleaks dir "${dir}" --config "${ROOT}/quality/security/config/gitleaks.toml" --report-format json --report-path "${out}" --redact --no-banner --exit-code 0`, { logFile: ctx.log(`${id}-gitleaks-tree`) });
      const f = gitleaksFindings(out);
      if (!f) return { status: "ERROR", summary: `Gitleaks não gerou relatório (exit ${r.code}).` };
      return { status: verdict(f), summary: `${f.length} possível(is) segredo(s) nos arquivos (sem ignorados pelo .gitignore).`, findings: f };
    },
  };
  return [gitMode, tree];
}

function semgrepCheck(scope) {
  const { id, label, srcDir } = scope;
  return {
    id: `${id}-semgrep`, group: scope.group, title: `SAST (Semgrep) — ${label}`, tool: "Semgrep",
    howTo: `quality/security/scan-sast.sh   # Docker, rulesets do registry (p/owasp-top-ten, p/java, ...)`,
    async run(ctx) {
      const R = join(TOOLS, "semgrep-rules");
      const dirs = ["java/lang/security", "java/spring", "java/jjwt", "java/java-jwt", "typescript/react/security", "typescript/lang/security",
        "javascript/browser/security", "javascript/lang/security", "javascript/express", "dockerfile/security", "yaml/kubernetes/security", "yaml/docker-compose/security"]
        .map((d) => join(R, d)).filter(existsSync);
      if (!dirs.length || !have("semgrep")) return notRun("Semgrep ou as regras locais não estão instalados em .tmp/tools.");
      const out = join(ctx.work, `${id}-semgrep.json`);
      rmSync(out, { force: true });
      const cfg = dirs.map((d) => `--config "${d}"`).join(" ");
      const own = existsSync(join(ROOT, "quality/security/config/semgrep-olympus.yml")) ? `--config "${ROOT}/quality/security/config/semgrep-olympus.yml"` : "";
      const r = await exec(`semgrep scan --metrics=off --quiet --disable-version-check --timeout 60 --json-output="${out}" --exclude=node_modules --exclude=target --exclude=dist --exclude=coverage --exclude=.tmp --exclude=quality/reports --exclude=quality/battery/report.mjs --exclude=k8s/overlays/prod/db-urls.yaml --exclude=k8s/overlays/prod/resources.yaml ${cfg} ${own} "${srcDir}"`,
        { cwd: srcDir, env: SEMGREP_HOME, logFile: ctx.log(`${id}-semgrep`), timeoutMs: 900_000 });
      const f = semgrepFindings(out, srcDir);
      if (!f) return { status: "ERROR", summary: `Semgrep não gerou relatório (exit ${r.code}).` };
      return { status: verdict(f), summary: `${f.length} achado(s) em ${dirs.length} conjuntos de regras locais.`, findings: f,
        notes: ["Regras vindas do repositório semgrep/semgrep-rules (registry semgrep.dev inacessível neste ambiente)."] };
    },
  };
}

function hadolintCheck(scope) {
  const { id, label, srcDir } = scope;
  return {
    id: `${id}-hadolint`, group: scope.group, title: `Dockerfiles (Hadolint) — ${label}`, tool: "Hadolint",
    howTo: `quality/security/scan-dockerfiles.sh`,
    async run(ctx) {
      if (!have("hadolint")) return notRun("hadolint não instalado.");
      const files = walkAll(srcDir, (p) => /(^|\/)(Dockerfile[^/]*|[^/]*\.Dockerfile)$/.test(p) && !p.includes("/quality/reports/"));
      if (!files.length) return notRun("Nenhum Dockerfile.");
      const cfg = join(ROOT, "quality/security/config/hadolint.yaml");
      const out = join(ctx.work, `${id}-hadolint.json`);
      const r = await exec(`hadolint --config "${cfg}" --format json ${files.map((f) => `"${f}"`).join(" ")} > "${out}"`, { logFile: ctx.log(`${id}-hadolint`) });
      const data = readJson(out, null);
      if (!Array.isArray(data)) return { status: "ERROR", summary: `Hadolint falhou (exit ${r.code}).` };
      const f = data.map((d) => ({ severity: d.level === "error" ? "HIGH" : d.level === "warning" ? "MEDIUM" : d.level === "info" ? "LOW" : "INFO",
        title: `${d.code}: ${d.message}`, location: `${rel(d.file, srcDir)}:${d.line}` }));
      return { status: verdict(f), summary: `${files.length} Dockerfile(s), ${f.length} achado(s).`, findings: f };
    },
  };
}

function npmAuditCheck(scope) {
  const { id, label, srcDir, npmDirs } = scope;
  return {
    id: `${id}-npm-audit`, group: scope.group, title: `Dependências npm (npm audit) — ${label}`, tool: "npm audit",
    howTo: `quality/security/scan-npm-audit.sh`,
    async run(ctx) {
      const findings = [];
      let pkgs = 0;
      for (const d of npmDirs) {
        const dir = join(srcDir, d);
        if (!existsSync(join(dir, "package-lock.json"))) continue;
        const out = join(ctx.work, `${id}-npm-audit-${d.replace(/\W/g, "_")}.json`);
        const r = await exec(`npm audit --json > "${out}"`, { cwd: dir, logFile: ctx.log(`${id}-npm-audit-${d.replace(/\W/g, "_")}`), timeoutMs: 180_000 });
        const data = readJson(out, null);
        if (!data || data.error) return { status: "ERROR", summary: `npm audit falhou em ${d} (exit ${r.code}): ${(data?.error?.summary || "").slice(0, 200)}` };
        pkgs += Object.keys(data.vulnerabilities || {}).length;
        for (const [name, v] of Object.entries(data.vulnerabilities || {})) {
          const advisories = (v.via || []).filter((x) => typeof x === "object").map((x) => x.title);
          const transitive = (v.via || []).filter((x) => typeof x === "string").map((x) => `via ${x}`);
          const fa = v.fixAvailable;
          findings.push({ severity: normSeverity(v.severity), title: `${name}${v.range ? ` (${v.range})` : ""}`, location: `${d}/package-lock.json`,
            detail: [...advisories, ...transitive].join("; ").slice(0, 300),
            fix: fa && typeof fa === "object" ? `npm audit fix → ${fa.name}@${fa.version}` : fa ? "npm audit fix" : "sem correção automática: atualize a dependência direta (npm outdated / npm update)" });
        }
      }
      if (!npmDirs.some((d) => existsSync(join(srcDir, d, "package-lock.json")))) return notRun("Sem package-lock.json.");
      return { status: verdict(findings), summary: `${pkgs} pacote(s) vulneráveis.`, findings };
    },
  };
}

/** SCA for the Maven tree (OSV database; Dependency-Check needs NVD which is unreachable here). */
function osvMavenCheck(scope) {
  const { id, label, srcDir } = scope;
  return {
    id: `${id}-osv-maven`, group: scope.group, title: `Dependências Java e npm (OSV) — ${label}`, tool: "osv-scanner",
    howTo: `quality/security/scan-dependency-check.sh   # OWASP Dependency-Check (NVD) via Docker/Maven; alternativa: osv-scanner scan source -r .`,
    async run(ctx) {
      if (!have("osv-scanner")) return notRun("osv-scanner não instalado.");
      const out = join(ctx.work, `${id}-osv.json`);
      rmSync(out, { force: true });
      const list = join(ctx.work, `${id}-deps.txt`);
      rmSync(list, { force: true });
      const pomDir = id === "platform" ? ctx.javaRoot : srcDir;
      const dl = await exec(`${ctx.mvn} -q -f "${join(pomDir, "pom.xml")}" dependency:list -DincludeScope=runtime -DappendOutput=true -DoutputFile="${list}" -Dsort=true`,
        { cwd: pomDir, logFile: ctx.log(`${id}-osv-deps`), timeoutMs: 900_000 });
      const comps = new Map();
      for (const line of text(list).split("\n")) {
        const m = /^\s+([\w.\-]+):([\w.\-]+):(?:jar|pom|war|bundle)(?::([\w.\-]+))?:([\w.\-]+):(?:compile|runtime|provided)/.exec(line);
        if (!m) continue;
        const [, g, a, , v] = m;
        if (g.startsWith("net.bombonato.olympus")) continue;
        comps.set(`${g}:${a}@${v}`, { type: "library", group: g, name: a, version: v, purl: `pkg:maven/${g}/${a}@${v}` });
      }
      if (!comps.size) return { status: "ERROR", summary: `Não foi possível resolver as dependências Maven (exit ${dl.code}).` };
      const bom = join(ctx.work, `${id}-bom.cdx.json`);
      writeFileSync(bom, JSON.stringify({ bomFormat: "CycloneDX", specVersion: "1.4", version: 1, components: [...comps.values()] }));
      // Accepted risks (with evidence and an expiry) exist only for the platform; modules are never covered by that file.
      const cfgFile = join(ROOT, "quality/security/config/osv-scanner.toml");
      const useCfg = id === "platform" && existsSync(cfgFile);
      const r = await exec(`osv-scanner scan source --offline-vulnerabilities --download-offline-databases ${useCfg ? `--config "${cfgFile}"` : ""} --sbom "${bom}" --format json --output-file "${out}"`, { logFile: ctx.log(`${id}-osv-maven`), timeoutMs: 900_000 });
      const res = osvFindings(out);
      if (!res) return { status: "ERROR", summary: `osv-scanner falhou (exit ${r.code}).` };
      const accepted = useCfg ? [...text(cfgFile).matchAll(/id = "([^"]+)"\nignoreUntil = (\S+)\nreason = "([^"]+)"/g)].map((m) => `Risco aceito até ${m[2]}: ${m[1]} — ${m[3]}`) : [];
      return { status: verdict(res.findings), summary: `${comps.size} dependência(s) Java resolvidas, ${res.findings.length} vulnerabilidade(s) conhecida(s).`, findings: res.findings, metrics: { dependencias: comps.size }, notes: accepted };
    },
  };
}

// ---------------------------------------------------------------------------------------------------------
// Platform checks
// ---------------------------------------------------------------------------------------------------------
export function platformChecks() {
  const G_Q = "Qualidade de código";
  const G_S = "Segurança — build/código";
  const G_R = "Segurança — execução (stack em execução)";
  const platform = { id: "platform", label: "plataforma Olympus", srcDir: ROOT, gitDir: ROOT, group: G_S, snapshot: true, npmDirs: ["frontend"] };
  const list = [];

  // ---- Quality
  list.push({
    id: "java-tests", group: G_Q, title: "Testes unitários Java + gates JaCoCo + Checkstyle", tool: "Maven (JUnit, JaCoCo, Checkstyle)",
    howTo: "mvn -B -Pquality verify   # ou: ./scripts/verify.sh",
    async run(ctx) {
      const r = await exec(`${ctx.mvn} -Pquality verify -Dsecurity.skip=true`, { cwd: ctx.javaRoot, logFile: ctx.log("java-tests"), timeoutMs: 1_800_000 });
      const p = parseJava(ctx.javaRoot);
      const findings = [...p.style];
      if (r.code !== 0) findings.unshift({ severity: "HIGH", title: "mvn verify falhou", location: "ver log", detail: (r.out.match(/\[ERROR\].*/g) || []).slice(0, 5).join(" | ").slice(0, 600) });
      for (const name of p.failing) findings.push({ severity: "HIGH", title: `Teste falhando: ${name}`, location: "surefire" });
      const lineMin = Math.min(...p.cov.map((c) => c.line), 100);
      return {
        status: r.code !== 0 ? "FAIL" : verdict(findings),
        summary: `${p.totals.tests} testes, ${p.totals.failures} falha(s), ${p.totals.errors} erro(s), ${p.totals.skipped} ignorado(s); menor cobertura de linhas por módulo: ${lineMin.toFixed(1)}% (gate 90%).`,
        findings, metrics: { testes: p.totals.tests, falhas: p.totals.failures + p.totals.errors },
        tables: [{ title: "Cobertura JaCoCo por módulo", head: ["Módulo", "Linhas %", "Branches %", "Linhas", "Branches"],
          rows: p.cov.map((c) => [c.module, c.line.toFixed(1), c.branch.toFixed(1), c.lines, c.branches]) }],
      };
    },
  });
  const fe = (id, title, cmd, howTo, parse) => ({
    id, group: G_Q, title, tool: "npm", howTo,
    async run(ctx) {
      if (!existsSync(join(ROOT, "frontend/node_modules"))) return notRun("frontend/node_modules ausente (rode npm ci).");
      const r = await exec(cmd, { cwd: join(ROOT, "frontend"), logFile: ctx.log(id), timeoutMs: 900_000 });
      return parse(r, ctx);
    },
  });
  list.push(fe("fe-typecheck", "TypeScript (tsc -b)", "npm run typecheck", "cd frontend && npm run typecheck", (r) => {
    const errs = (r.out.match(/error TS\d+:.*/g) || []).map((l) => ({ severity: "HIGH", title: l.slice(0, 200), location: "frontend" }));
    return { status: r.code === 0 ? "PASS" : "FAIL", summary: r.code === 0 ? "Sem erros de tipo." : `${errs.length} erro(s) de tipo.`, findings: errs };
  }));
  list.push(fe("fe-lint", "ESLint", "npx eslint . -f json -o ../.tmp/battery/eslint.json || true", "cd frontend && npm run lint", (r, ctx) => {
    const data = readJson(join(ROOT, ".tmp/battery/eslint.json"), null);
    if (!data) return { status: "ERROR", summary: "ESLint não gerou relatório." };
    const f = [];
    for (const file of data) for (const m of file.messages) f.push({ severity: m.severity === 2 ? "MEDIUM" : "LOW", title: `${m.ruleId || "parse"}: ${m.message}`.slice(0, 200), location: `${rel(file.filePath, join(ROOT, "frontend"))}:${m.line}` });
    return { status: verdict(f, "MEDIUM"), summary: `${data.reduce((a, x) => a + x.errorCount, 0)} erro(s), ${data.reduce((a, x) => a + x.warningCount, 0)} aviso(s).`, findings: f };
  }));
  list.push(fe("fe-tests", "Testes + cobertura frontend (Vitest)", "npm run test:coverage", "cd frontend && npm run test:coverage", (r) => {
    const tests = /Tests\s+(?:(\d+) failed \| )?(\d+) passed/.exec(r.out);
    const all = /All files\s*\|\s*([\d.]+)\s*\|\s*([\d.]+)\s*\|\s*([\d.]+)\s*\|\s*([\d.]+)/.exec(r.out);
    const f = [];
    if (r.code !== 0) f.push({ severity: "HIGH", title: "Vitest falhou ou cobertura abaixo do limite", location: "frontend", detail: (r.out.match(/(ERROR|FAIL|threshold).*/g) || []).slice(0, 5).join(" | ").slice(0, 500) });
    return { status: r.code === 0 ? "PASS" : "FAIL", findings: f,
      summary: `${tests ? `${tests[2]} testes passando${tests[1] ? `, ${tests[1]} falhando` : ""}` : "testes: ?"}${all ? `; cobertura stmts ${all[1]}% / branches ${all[2]}% / funcs ${all[3]}% / lines ${all[4]}% (limites 90/82/90/90)` : ""}.` };
  }));
  list.push(fe("fe-build", "Build de produção do frontend", "npm run build", "cd frontend && npm run build", (r) => ({
    status: r.code === 0 ? "PASS" : "FAIL", summary: r.code === 0 ? "Build OK." : "Build falhou.",
    findings: r.code === 0 ? [] : [{ severity: "HIGH", title: "vite build falhou", location: "frontend", detail: r.out.slice(-400) }] })));
  list.push({
    id: "shellcheck", group: G_Q, title: "Scripts shell (ShellCheck + bash -n)", tool: "ShellCheck",
    howTo: "scripts/lint-shell.sh",
    async run(ctx) {
      if (!have("shellcheck")) return notRun("shellcheck não instalado.");
      const ls = await exec("git ls-files '*.sh'", { cwd: ROOT });
      const files = ls.out.trim().split("\n").filter(Boolean);
      const out = join(ctx.work, "shellcheck.json");
      await exec(`shellcheck -x --severity=info --format=json1 ${files.map((f) => `"${f}"`).join(" ")} > "${out}"`, { cwd: ROOT, logFile: ctx.log("shellcheck") });
      const data = readJson(out, null);
      if (!data) return { status: "ERROR", summary: "ShellCheck não gerou relatório." };
      const f = (data.comments || []).map((c) => ({ severity: c.level === "error" ? "HIGH" : c.level === "warning" ? "MEDIUM" : "LOW", title: `SC${c.code}: ${c.message}`, location: `${c.file}:${c.line}` }));
      for (const file of files) {
        const r = await exec(`bash -n "${file}"`, { cwd: ROOT });
        if (r.code !== 0) f.push({ severity: "HIGH", title: "Erro de sintaxe (bash -n)", location: file, detail: r.out.slice(0, 200) });
      }
      return { status: verdict(f), summary: `${files.length} script(s) analisados, ${f.length} achado(s).`, findings: f };
    },
  });
  list.push({ id: "sonarqube", group: G_Q, title: "SonarQube (qualidade, duplicação, cobertura, hotspots)", tool: "SonarQube",
    howTo: "cd quality/sonarqube && cp .env.example .env && ./bootstrap.sh && ./analyze.sh",
    async run(ctx) { return ctx.dockerOk ? ctx.runScript("sonarqube", "quality/sonarqube/analyze.sh") : notRun("Requer Docker (daemon inacessível neste ambiente: permission denied no docker.sock)."); } });

  // ---- Security build-time (platform)
  list.push(...gitleaksChecks(platform), semgrepCheck(platform), npmAuditCheck(platform), osvMavenCheck(platform), hadolintCheck(platform));
  list.push({
    id: "iac", group: G_S, title: "IaC: política do Docker Compose", tool: "scan-iac.sh (compose policy)",
    howTo: "quality/security/scan-iac.sh   # inclui Trivy config via Docker",
    async run(ctx) {
      const r = await exec(`IAC_SKIP_TRIVY=${ctx.dockerOk ? 0 : 1} bash quality/security/scan-iac.sh`, { logFile: ctx.log("iac"), timeoutMs: 600_000 });
      const data = readJson(join(REPORTS, "iac/compose-findings.json"), null);
      if (!data) return { status: "ERROR", summary: `scan-iac não gerou relatório (exit ${r.code}).` };
      const f = data.map((d) => ({ severity: normSeverity(d.sev), title: `${d.rule}: ${d.msg}`, location: `${d.compose} :: ${d.service}` }));
      const trivy = readJson(join(REPORTS, "iac/trivy-config.json"), null);
      if (ctx.dockerOk && trivy) for (const res of trivy.Results || []) for (const m of res.Misconfigurations || []) if (m.Status === "FAIL") f.push({ severity: normSeverity(m.Severity), title: `${m.ID}: ${m.Title}`, location: res.Target });
      return { status: verdict(f), summary: `${f.length} achado(s) na política de Compose${ctx.dockerOk ? " e Trivy config" : ""}.`, findings: f };
    },
  });
  list.push({
    id: "kube-linter", group: G_S, title: "Kubernetes (kube-linter, overlays renderizados)", tool: "kube-linter",
    howTo: "quality/security/scan-kube-linter.sh",
    async run(ctx) {
      if (!have("kube-linter")) return notRun("kube-linter não instalado.");
      const dir = join(ctx.work, "k8s-render");
      rmSync(dir, { recursive: true, force: true });
      mkdirSync(dir, { recursive: true });
      const script = `set -e; . "${ROOT}/quality/lib/common.sh"; tmp=$(mktemp -d); cp -R "${ROOT}/k8s" "$tmp/k8s"; mkdir -p "$tmp/templates"; cp -R "${ROOT}/templates/module" "$tmp/templates/module";
        for d in "$tmp"/k8s/overlays/*/ "$tmp/templates/module/k8s"; do n=$(basename "$(dirname "$d")")-$(basename "$d"); [ -f "$d/kustomization.yaml" ] || continue; stub_kustomize_inputs "$d"; kubectl kustomize "$d" > "${dir}/$n.yaml" || echo "render failed: $n"; done
        kube-linter lint --config "${ROOT}/quality/security/config/kube-linter.yaml" --format json "${dir}" > "${dir}/report.json" || true`;
      const r = await exec(script, { logFile: ctx.log("kube-linter") });
      const data = readJson(join(dir, "report.json"), null);
      if (!data) return { status: "ERROR", summary: `kube-linter falhou (exit ${r.code}).` };
      const f = (data.Reports || []).map((x) => ({ severity: "HIGH", title: `${x.Check}: ${x.Diagnostic?.Message}`, location: `${x.Object?.K8sObject?.GroupVersionKind?.Kind}/${x.Object?.K8sObject?.Name}` }));
      return { status: verdict(f), summary: `${f.length} achado(s) nos manifests renderizados.`, findings: f };
    },
  });
  list.push({
    id: "spotbugs", group: G_S, title: "SAST Java (SpotBugs + FindSecBugs)", tool: "SpotBugs/FindSecBugs",
    howTo: "quality/security/scan-spotbugs.sh   # ou: mvn -Psecurity verify",
    async run(ctx) {
      const r = await exec("bash quality/security/scan-spotbugs.sh", { logFile: ctx.log("spotbugs"), timeoutMs: 1_800_000 });
      const tsv = text(join(REPORTS, "spotbugs/findings.tsv")).trim();
      if (/Operation not permitted/.test(r.out) && !tsv) return { status: "BLOCKED", summary: "Bloqueado pelo CrowdStrike (ignorado por decisão do usuário): o SpotBugs cria um subprocesso Java que recebe “Operation not permitted” neste ambiente." };
      if (r.code === 2 && !tsv) return { status: "ERROR", summary: "SpotBugs não pôde executar (ver log).", findings: [{ severity: "INFO", title: "Falha de execução", location: "log", detail: r.out.slice(-500) }] };
      const f = tsv.split("\n").filter(Boolean).map((l) => {
        const [rank, type, module, cls] = l.split("\t");
        const n = Number(rank);
        return { severity: n <= 4 ? "CRITICAL" : n <= 9 ? "HIGH" : n <= 14 ? "MEDIUM" : "LOW", title: type, location: `${module} :: ${cls}`, detail: `rank ${rank}` };
      });
      return { status: verdict(f), summary: `${f.length} achado(s) de segurança no bytecode.`, findings: f };
    },
  });
  list.push({
    id: "sbom", group: G_S, title: "SBOM (inventário de componentes)", tool: "Syft",
    howTo: "quality/security/sbom.sh",
    async run(ctx) {
      if (!have("syft")) return notRun("syft não instalado.");
      const out = join(ctx.work, "sbom.cdx.json");
      await exec(`syft dir:"${ROOT}" --exclude './.tmp/**' --exclude './quality/reports/**' --exclude '**/node_modules/**' -o cyclonedx-json="${out}" -q`, { logFile: ctx.log("sbom"), timeoutMs: 600_000 });
      const d = readJson(out, null);
      if (!d) return { status: "ERROR", summary: "Syft não gerou SBOM." };
      return { status: "PASS", summary: `${(d.components || []).length} componente(s) inventariados (informativo).`, metrics: { componentes: (d.components || []).length } };
    },
  });
  for (const [id, title, tool, how, why] of [
    ["trivy", "Trivy (config / filesystem / imagens)", "Trivy", "docker run --rm -v \"$PWD:/scan:ro\" aquasec/trivy:0.76.2 config /scan   # ou: quality/security/scan-iac.sh e quality/security/scan-images.sh", "trivy"],
    ["dependency-check", "OWASP Dependency-Check (NVD)", "Dependency-Check", "NVD_API_KEY=... mvn -Psecurity verify   # ou quality/security/scan-dependency-check.sh", "nvd"],
    ["docker-build-secure", "Build Docker com SECURITY_SCAN=true", "Docker build", "OLYMPUS_SECURITY_SCAN=true docker compose build   # ou scripts/build-secure.sh", "docker"],
    ["trivy-image", "Scan de imagens construídas", "Trivy", "quality/security/scan-images.sh --build", "docker"],
  ]) {
    list.push({ id, group: G_S, title, tool, howTo: how,
      async run(ctx) {
        if (why === "trivy") return { status: "BLOCKED", summary: "Bloqueado pelo CrowdStrike (ignorado por decisão do usuário): o binário trivy recebe SIGKILL (exit 137) neste ambiente." };
        if (why === "nvd") {
          if (ctx.dockerOk) return ctx.runScript(id, "quality/security/scan-dependency-check.sh");
          return notRun("A base NVD (nvd.nist.gov) é inacessível neste ambiente. Substituído por consulta à base OSV (check “Dependências Java e npm (OSV)”).");
        }
        return ctx.dockerOk ? ctx.runScript(id, id === "trivy-image" ? "quality/security/scan-images.sh" : "scripts/build-secure.sh") : notRun("Requer Docker (daemon inacessível neste ambiente).");
      } });
  }

  // ---- Runtime
  list.push({
    id: "rt-headers", group: G_R, title: "Cabeçalhos HTTP, CORS e Actuator", tool: "headers-check.sh (curl)",
    howTo: "quality/security/runtime/headers-check.sh",
    async run(ctx) {
      const r = await exec("bash quality/security/runtime/headers-check.sh", { env: ctx.runtimeEnv, logFile: ctx.log("rt-headers") });
      const data = readJson(join(REPORTS, "runtime/headers/headers.json"), null);
      const arr = Array.isArray(data) ? data : data?.findings;
      if (!arr) return { status: "ERROR", summary: `headers-check não gerou relatório (exit ${r.code}).` };
      const f = arr.map((d) => ({ severity: normSeverity(d.severity), title: `${d.check}: ${d.detail}`, location: d.url }));
      return { status: verdict(f), summary: `${f.length} achado(s) em ${ctx.runtimeEnv.FRONTEND_URL} e ${ctx.runtimeEnv.GATEWAY_URL}.`, findings: f };
    },
  });
  list.push({
    id: "rt-api-smoke", group: G_R, title: "API: /internal bloqueado, JWT obrigatório, isolamento entre tenants", tool: "api-smoke.sh (curl)",
    howTo: "cp quality/security/runtime/.env.example quality/security/runtime/.env  # preencher usuário/senha root locais\nquality/security/runtime/run.sh --only api-smoke",
    async run(ctx) {
      const r = await exec("bash quality/security/runtime/api-smoke.sh", { env: ctx.runtimeEnv, logFile: ctx.log("rt-api-smoke") });
      const lines = text(join(REPORTS, "runtime/api-smoke/api-smoke.txt")).split("\n");
      const pass = lines.filter((l) => /^\s+PASS /.test(l)).length;
      const fails = lines.filter((l) => /^\s+FAIL /.test(l));
      const loginFail = fails.filter((l) => /login as/.test(l));
      const real = fails.filter((l) => !/login as/.test(l));
      const f = real.map((l) => ({ severity: "HIGH", title: l.replace(/^\s+FAIL /, ""), location: "api-smoke" }));
      const notes = loginFail.length ? ["A parte 3 (isolamento entre tenants) NÃO foi executada: sem credenciais de scan (OLYMPUS_SCAN_USER/OLYMPUS_SCAN_PASSWORD em quality/security/runtime/.env). As seções 1 e 2 foram executadas."] : [];
      return { status: f.length ? "FAIL" : loginFail.length ? "WARN" : "PASS", findings: loginFail.length ? [...f, { severity: "LOW", title: "Isolamento entre tenants não testado em execução (sem credenciais)", location: "api-smoke §3", detail: "Cobertura por testes unitários/integração existe; falta a verificação ponta a ponta na stack." }] : f,
        summary: `${pass} verificação(ões) PASS, ${real.length} FAIL${loginFail.length ? "; §3 (tenants) pulada por falta de credenciais" : ""}.`, notes, metrics: { pass, fail: real.length } };
    },
  });
  list.push({
    id: "rt-nuclei", group: G_R, title: "Nuclei (templates seguros)", tool: "Nuclei",
    howTo: "quality/security/runtime/nuclei.sh",
    async run(ctx) {
      if (!have("nuclei")) return notRun("nuclei não instalado.");
      const tpl = join(TOOLS, "nuclei-templates");
      if (!existsSync(join(tpl, "http"))) {
        mkdirSync(tpl, { recursive: true });
        const d = await exec(`curl -sSL -m 300 https://codeload.github.com/projectdiscovery/nuclei-templates/tar.gz/refs/heads/main | tar -xz -C "${tpl}" --strip-components=1`, { logFile: ctx.log("rt-nuclei-templates"), timeoutMs: 400_000 });
        if (!existsSync(join(tpl, "http"))) return { status: "ERROR", summary: `Falha ao baixar os templates (exit ${d.code}).` };
      }
      const f = [];
      for (const [name, url] of [["frontend", ctx.runtimeEnv.FRONTEND_URL], ["gateway", ctx.runtimeEnv.GATEWAY_URL]]) {
        const out = join(ctx.work, `nuclei-${name}.jsonl`);
        rmSync(out, { force: true });
        const dirs = ["http/misconfiguration", "http/exposures", "http/exposed-panels"].filter((d) => existsSync(join(tpl, d))).map((d) => `-t "${join(tpl, d)}"`).join(" ");
        const r = await exec(`nuclei -u "${url}" ${dirs} -etags dos,fuzz,fuzzing,intrusive,brute-force,bruteforce -ni -duc -disable-update-check -rate-limit 50 -c 25 -retries 0 -max-host-error 30 -timeout 5 -silent -jsonl -o "${out}"`,
          { env: SEMGREP_HOME, logFile: ctx.log(`rt-nuclei-${name}`), timeoutMs: 420_000 });
        if (!existsSync(out)) { if (r.code !== 0) return { status: "ERROR", summary: `Nuclei falhou em ${name} (exit ${r.code}).` }; writeFileSync(out, ""); }
        for (const line of text(out).split("\n").filter(Boolean)) {
          try {
            const j = JSON.parse(line);
            f.push({ severity: normSeverity(j.info?.severity), title: `${j["template-id"]}: ${j.info?.name}`, location: j["matched-at"] });
          } catch { /* skip */ }
        }
      }
      return { status: verdict(f), summary: `${f.length} achado(s) (info conta como informativo).`, findings: f };
    },
  });
  list.push({
    id: "rt-nikto", group: G_R, title: "Nikto (servidor web)", tool: "Nikto",
    howTo: "quality/security/runtime/nikto.sh",
    async run(ctx) {
      const dir = join(TOOLS, "nikto");
      if (!existsSync(join(dir, "program/nikto.pl"))) {
        mkdirSync(dir, { recursive: true });
        await exec(`curl -sSL -m 120 https://codeload.github.com/sullo/nikto/tar.gz/refs/tags/2.6.1 | tar -xz -C "${dir}" --strip-components=1`, { logFile: ctx.log("rt-nikto-download") });
        if (!existsSync(join(dir, "program/nikto.pl"))) return notRun("Não foi possível baixar o Nikto (github.com).");
      }
      const f = [];
      let spaFallback = 0;
      for (const [name, url] of [["frontend", ctx.runtimeEnv.FRONTEND_URL], ["gateway", ctx.runtimeEnv.GATEWAY_URL]]) {
        const out = join(ctx.work, `nikto-${name}.json`);
        rmSync(out, { force: true });
        const r = await exec(`perl program/nikto.pl -h "${url}" -Format json -output "${out}" -nointeractive -maxtime 240s -Tuning 123bde`, { cwd: dir, logFile: ctx.log(`rt-nikto-${name}`), timeoutMs: 400_000 });
        const data = readJson(out, null);
        if (!data) return { status: "ERROR", summary: `Nikto falhou em ${name} (exit ${r.code}).`, findings: [{ severity: "INFO", title: "Nikto sem relatório", location: name, detail: r.out.slice(-300) }] };
        const vulns = (Array.isArray(data) ? data : [data]).flatMap((h) => h.vulnerabilities || []);
        // The SPA answers 200 with index.html for ANY path (client-side routing): probes such as /.bash_history are not real hits.
        const root = await fetch(url, { signal: AbortSignal.timeout(15000) }).then((r) => r.text()).catch(() => null);
        for (const v of vulns) {
          const path = v.url || "";
          if (root && path && path !== "/") {
            const body = await fetch(`${url}${path}`, { signal: AbortSignal.timeout(15000) }).then((r) => r.text()).catch(() => null);
            if (body === root) { spaFallback += 1; continue; }
          }
          f.push({ severity: "LOW", title: String(v.msg).slice(0, 220), location: `${url}${path}` });
        }
      }
      return { status: verdict(f, "MEDIUM"), summary: `${f.length} observação(ões) do Nikto.`, findings: f,
        notes: spaFallback ? [`${spaFallback} observação(ões) descartada(s): o caminho devolve o index.html da SPA (fallback de roteamento), não um arquivo real.`] : [] };
    },
  });
  list.push({
    id: "rt-zap", group: G_R, title: "OWASP ZAP (spider + varredura passiva)", tool: "OWASP ZAP",
    howTo: "quality/security/runtime/run.sh --only zap   # baseline via Docker; --full para varredura ativa",
    async run(ctx) {
      if (ctx.dockerOk) return ctx.runScript("rt-zap", "quality/security/runtime/zap.sh");
      return zapNative(ctx);
    },
  });
  list.push({ id: "rt-containers", group: G_R, title: "Hardening dos containers em execução", tool: "docker inspect", howTo: "quality/security/runtime/containers.sh",
    async run(ctx) { return ctx.dockerOk ? ctx.runScript("rt-containers", "quality/security/runtime/containers.sh") : notRun("Requer Docker (daemon inacessível neste ambiente)."); } });
  return list;
}

/** ZAP daemon (no Docker): spider + PASSIVE scan only — no attack traffic, safe for the shared dev stack. */
async function zapNative(ctx) {
  const dir = join(TOOLS, "zap", "ZAP_2.17.0");
  if (!existsSync(join(dir, "zap.sh"))) return notRun("ZAP não instalado em .tmp/tools/zap.");
  const port = 8190;
  const api = (path) => fetch(`http://127.0.0.1:${port}${path}`, { signal: AbortSignal.timeout(30000) }).then((r) => r.json());
  const javaHome = process.env.JAVA_HOME || join(process.env.HOME || "", ".sdkman/candidates/java/current");
  const logFile = ctx.log("rt-zap");
  mkdirSync(join(logFile, ".."), { recursive: true });
  const child = spawn("bash", ["-c", `exec ./zap.sh -daemon -host 127.0.0.1 -port ${port} -dir "${join(TOOLS, "zap-home")}" -config api.disablekey=true -config api.addrs.addr.name=127.0.0.1 -config api.addrs.addr.regex=false >"${logFile}" 2>&1`],
    { cwd: dir, env: { ...process.env, JAVA_HOME: javaHome, PATH: `${javaHome}/bin:${process.env.PATH}` }, detached: true });
  const stop = async () => { try { await api("/JSON/core/action/shutdown/"); } catch { /* ignore */ } try { process.kill(-child.pid, "SIGKILL"); } catch { /* gone */ } };
  try {
    let up = false;
    for (let i = 0; i < 60 && !up; i += 1) {
      await new Promise((r) => setTimeout(r, 3000));
      up = await api("/JSON/core/view/version/").then(() => true, () => false);
    }
    if (!up) return { status: "ERROR", summary: "O daemon do ZAP não iniciou em 3 minutos (ver log)." };
    const findings = [];
    const seen = new Set();
    let urls = 0;
    for (const target of [ctx.runtimeEnv.FRONTEND_URL, ctx.runtimeEnv.GATEWAY_URL]) {
      const { scan } = await api(`/JSON/spider/action/scan/?url=${encodeURIComponent(target)}&recurse=true&maxChildren=60`);
      for (let i = 0; i < 80; i += 1) {
        await new Promise((r) => setTimeout(r, 3000));
        const st = await api(`/JSON/spider/view/status/?scanId=${scan}`);
        if (Number(st.status) >= 100) break;
      }
      for (let i = 0; i < 40; i += 1) {
        const left = await api("/JSON/pscan/view/recordsToScan/");
        if (Number(left.recordsToScan) === 0) break;
        await new Promise((r) => setTimeout(r, 3000));
      }
      const alerts = await api(`/JSON/core/view/alerts/?baseurl=${encodeURIComponent(target)}&start=0&count=500`);
      for (const a of alerts.alerts || []) {
        if (a.confidence === "False Positive") continue;
        const key = `${a.pluginId}|${a.url}`;
        if (seen.has(key)) continue;
        seen.add(key);
        findings.push({ severity: normSeverity(a.risk === "Informational" ? "INFO" : a.risk), title: `${a.alert}`, location: a.url, detail: String(a.solution || "").replace(/\s+/g, " ").slice(0, 300) });
      }
      urls += ((await api(`/JSON/core/view/urls/?baseurl=${encodeURIComponent(target)}`)).urls || []).length;
    }
    return { status: verdict(findings), findings, summary: `${findings.length} alerta(s) passivo(s) do ZAP em frontend + gateway (${urls} URL(s) descobertas).`,
      notes: ["Somente spider + varredura passiva (sem tráfego de ataque). Varredura ativa: quality/security/runtime/run.sh --full (Docker)."] };
  } finally {
    await stop();
  }
}

// ---------------------------------------------------------------------------------------------------------
// Module checks (static analysis of module repositories + contract rules)
// ---------------------------------------------------------------------------------------------------------
export function moduleChecks(mod) {
  const G = `Módulo ${mod.name}`;
  const scope = { id: `mod-${mod.name}`, label: mod.name, group: G, srcDir: mod.work, gitDir: mod.gitDir, snapshot: false, npmDirs: mod.npmDirs };
  const list = [];
  list.push(...gitleaksChecks(scope), semgrepCheck(scope), hadolintCheck(scope), npmAuditCheck(scope));
  if (mod.hasPom) list.push(osvMavenCheck(scope));
  if (mod.hasPom) {
    list.push({
      id: `${scope.id}-java-tests`, group: G, title: `Testes Java + cobertura — ${mod.name}`, tool: "Maven",
      howTo: `cd ${mod.path} && mvn -B verify`,
      async run(ctx) {
        const r = await exec(`${ctx.mvn} -f "${join(mod.work, "pom.xml")}" verify -Dsecurity.skip=true`, { cwd: mod.work, logFile: ctx.log(`${scope.id}-java-tests`), timeoutMs: 1_800_000 });
        const p = parseJava(mod.work);
        const f = [...p.style];
        if (r.code !== 0) f.unshift({ severity: "HIGH", title: "mvn verify falhou", location: mod.name, detail: (r.out.match(/\[ERROR\].*/g) || []).slice(0, 5).join(" | ").slice(0, 600) });
        return { status: r.code !== 0 ? "FAIL" : verdict(f), findings: f,
          summary: `${p.totals.tests} testes, ${p.totals.failures + p.totals.errors} falha(s)/erro(s); ${p.cov.map((c) => `${c.module} linhas ${c.line.toFixed(1)}%`).join(", ") || "sem relatório JaCoCo"}.`,
          tables: p.cov.length ? [{ title: "Cobertura JaCoCo", head: ["Módulo", "Linhas %", "Branches %"], rows: p.cov.map((c) => [c.module, c.line.toFixed(1), c.branch.toFixed(1)]) }] : [] };
      },
    });
  }
  list.push({
    id: `${scope.id}-contract`, group: G, title: `Contrato de módulo Olympus (regras estáticas) — ${mod.name}`, tool: "regras do Olympus",
    howTo: "docs/module-authoring.md (checklist) — rode as regras: node quality/battery/run.mjs --only mod-" + mod.name + "-contract",
    async run() {
      const f = [];
      const compose = mod.composeFiles.map((p) => ({ p, t: text(p) }));
      const main = compose.find((c) => basename(c.p) === "docker-compose.yml");
      if (!main) return { status: "ERROR", summary: "docker-compose.yml não encontrado." };
      const ports = main.t.split("\n").filter((l) => /^\s*ports:/.test(l));
      if (ports.length) f.push({ severity: "HIGH", title: "Compose principal publica porta no host", location: rel(main.p, mod.path), detail: "Módulos só devem ser acessíveis pelo gateway (porta apenas em docker-compose.debug.yml)." });
      if (!/olympus-net/.test(main.t) || !/external:\s*true/.test(main.t)) f.push({ severity: "HIGH", title: "Não usa a rede externa olympus-net", location: rel(main.p, mod.path) });
      if (!/image:\s*postgres/.test(main.t)) f.push({ severity: "HIGH", title: "Sem banco Postgres próprio no compose do módulo", location: rel(main.p, mod.path), detail: "Cada módulo MUST ter o seu próprio banco." });
      if (/olympus_(auth|registry|core)/.test(main.t)) f.push({ severity: "CRITICAL", title: "Referencia banco da plataforma (olympus_auth/registry/core)", location: rel(main.p, mod.path) });
      const dbPorts = /postgres[\s\S]*?ports:/.test(main.t);
      if (dbPorts) f.push({ severity: "MEDIUM", title: "Banco do módulo pode estar publicado no host", location: rel(main.p, mod.path) });
      const secretLike = main.t.split("\n").filter((l) => /(PASSWORD|SECRET|TOKEN|KEY)\w*:\s*["']?[A-Za-z0-9!@#$%^&*_\-]{6,}["']?\s*$/.test(l) && !/\$\{/.test(l));
      for (const l of secretLike) f.push({ severity: "MEDIUM", title: "Credencial literal no compose", location: `${rel(main.p, mod.path)}`, detail: l.trim().replace(/:\s*.*/, ": <literal>") });
      const java = walkAll(mod.work, (p) => p.endsWith(".java"));
      const sources = java.map((p) => ({ p, t: text(p) }));
      const entities = sources.filter((s) => /@Entity\b/.test(s.t));
      const unscoped = entities.filter((s) => !/TenantScopedEntity|@TenantId/.test(s.t));
      for (const s of unscoped) f.push({ severity: "HIGH", title: "Entidade sem escopo de tenant (TenantScopedEntity)", location: rel(s.p, mod.work), detail: "Dados de um tenant poderiam ser vistos por outro." });
      const controllers = sources.filter((s) => /@(Rest)?Controller\b/.test(s.t));
      for (const s of controllers) {
        const methods = (s.t.match(/@(Get|Post|Put|Patch|Delete)Mapping/g) || []).length;
        const guarded = (s.t.match(/@RequiresPermission/g) || []).length;
        if (methods > guarded && !/@RequiresPermission[\s\S]{0,80}class\s/.test(s.t)) f.push({ severity: "MEDIUM", title: `Endpoints sem @RequiresPermission (${methods - guarded} de ${methods})`, location: rel(s.p, mod.work) });
      }
      const mig = walkAll(mod.work, (p) => /db\/migration\/V.*\.sql$/.test(p));
      if (!mig.length) f.push({ severity: "HIGH", title: "Sem migrações Flyway (db/migration)", location: mod.name });
      const migText = mig.map(text).join("\n");
      if (/olympus_(auth|registry|core)\./.test(migText)) f.push({ severity: "CRITICAL", title: "Migração toca tabelas da plataforma", location: mod.name });
      const tracked = mod.gitDir ? (trackedFiles(mod)) : [];
      for (const t of tracked) if (/(^|\/)\.env$|\.pem$|\.key$/.test(t)) f.push({ severity: "HIGH", title: "Arquivo sensível versionado", location: t });
      if (mod.gitDir && !/(^|\n)\.env\b/.test(text(join(mod.path, ".gitignore")))) f.push({ severity: "MEDIUM", title: ".gitignore não ignora .env", location: ".gitignore" });
      return { status: verdict(f), summary: `${entities.length} entidade(s), ${controllers.length} controller(s), ${mig.length} migração(ões); ${f.length} violação(ões) do contrato.`, findings: f,
        metrics: { entidades: entities.length, controllers: controllers.length, migracoes: mig.length } };
    },
  });
  if (mod.registry) list.push(moduleRuntimeCheck(mod, scope));
  return list;
}

/** Black-box checks of an ACTIVE module through the gateway: JWT enforcement and cross-tenant isolation. */
function moduleRuntimeCheck(mod, scope) {
  return {
    id: `${scope.id}-runtime`, group: scope.group, title: `Em execução via gateway: JWT, erros 5xx e isolamento entre tenants — ${mod.name}`, tool: "HTTP (gateway)",
    howTo: "quality/security/runtime/run.sh --only api-smoke   # base; este check repete o isolamento nos endpoints do módulo",
    async run(ctx) {
      const creds = scanCreds();
      if (!creds) return notRun("Sem credenciais de scan (quality/security/runtime/.env).");
      const gw = ctx.runtimeEnv.GATEWAY_URL;
      const base = `${gw}/api/modules/${mod.registry.routePrefix}`;
      const tokenA = await gatewayLogin(gw, creds).catch(() => null);
      if (!tokenA) return { status: "ERROR", summary: "Login de scan falhou no gateway." };
      // GET endpoints without path variables, from the module sources.
      const paths = new Set();
      for (const p of walkAll(mod.work, (f) => f.endsWith(".java"))) {
        const t = text(p);
        if (!/@(Rest)?Controller\b/.test(t)) continue;
        const cls = /@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"/.exec(t)?.[1] || "";
        for (const m of t.matchAll(/@GetMapping(?:\(\s*(?:value\s*=\s*)?"([^"{]*)"\s*\))?/g)) paths.add(`${cls}${m[1] ?? ""}`);
      }
      const list = [...paths].filter((x) => x && !x.includes("{")).slice(0, 14);
      if (!list.length) return notRun("Nenhum endpoint GET sem variável de caminho encontrado.");
      const f = [];
      const b64 = (o) => Buffer.from(JSON.stringify(o)).toString("base64url");
      const none = `${b64({ alg: "none", typ: "JWT" })}.${b64({ sub: "rootuser", root: true, iss: "olympus", exp: 4102444800 })}.`;
      const get = async (path, token) => {
        const r = await fetch(`${base}${path}`, { headers: token ? { Authorization: `Bearer ${token}` } : {}, signal: AbortSignal.timeout(20000) }).catch(() => null);
        if (!r) return { status: 0, body: null };
        const txt = await r.text();
        let body = null;
        try { body = JSON.parse(txt); } catch { /* not json */ }
        return { status: r.status, body };
      };
      let checks = 0;
      for (const path of list) {
        for (const [what, token] of [["sem token", ""], ["token inválido", "not-a-jwt"], ["token alg=none", none]]) {
          checks += 1;
          const r = await get(path, token);
          if (r.status !== 401) f.push({ severity: "HIGH", title: `GET ${path} ${what} retornou ${r.status} (esperado 401)`, location: `${base}${path}` });
        }
      }
      const idsA = new Map();
      for (const path of list) {
        const r = await get(path, tokenA);
        checks += 1;
        if (r.status >= 500 || r.status === 0) f.push({ severity: "MEDIUM", title: `GET ${path} autenticado retornou ${r.status || "sem resposta"}`, location: `${base}${path}` });
        const arr = Array.isArray(r.body) ? r.body : Array.isArray(r.body?.content) ? r.body.content : [];
        idsA.set(path, { status: r.status, ids: new Set(arr.map((x) => x?.id).filter((x) => x !== undefined && x !== null).map(String)) });
      }
      // Cross-tenant: a brand-new tenant must not see any record id that tenant A sees.
      let tenantB = null;
      const auth = { Authorization: `Bearer ${tokenA}`, "Content-Type": "application/json" };
      let compared = 0;
      const platformTenantIds = new Set();
      try {
        const tl = await fetch(`${gw}/api/auth/tenants`, { headers: auth, signal: AbortSignal.timeout(20000) }).then((r) => r.json()).catch(() => null);
        for (const t of Array.isArray(tl) ? tl : Array.isArray(tl?.content) ? tl.content : []) if (t?.id !== undefined && t?.id !== null) platformTenantIds.add(String(t.id));
        const suffix = Math.random().toString(36).slice(2, 8);
        const created = await fetch(`${gw}/api/auth/tenants`, { method: "POST", headers: auth, body: JSON.stringify({ key: `batt-${suffix}`, name: `Battery ${suffix}` }) }).then((r) => r.json()).catch(() => ({}));
        tenantB = created.id || null;
        const tokenB = tenantB ? (await fetch(`${gw}/api/auth/auth/switch-tenant`, { method: "POST", headers: auth, body: JSON.stringify({ tenantId: tenantB }) }).then((r) => r.json()).catch(() => ({}))).accessToken : null;
        if (!tokenB) f.push({ severity: "LOW", title: "Não foi possível criar/alternar para um tenant temporário", location: "gateway", detail: "Isolamento entre tenants não verificado no módulo." });
        else {
          for (const path of list) {
            const a = idsA.get(path);
            if (!a || a.ids.size === 0) continue;
            const r = await get(path, tokenB);
            compared += 1;
            const arr = Array.isArray(r.body) ? r.body : Array.isArray(r.body?.content) ? r.body.content : [];
            // Platform tenant ids (served by modules such as /admin/tenants for the tenant picker) are global data, not tenant-scoped records.
            const leaked = arr.map((x) => String(x?.id)).filter((id) => a.ids.has(id) && !platformTenantIds.has(id));
            if (leaked.length) f.push({ severity: "CRITICAL", title: `Vazamento entre tenants em GET ${path}: ${leaked.length} registro(s) do tenant A visíveis no tenant B`, location: `${base}${path}` });
          }
        }
      } finally {
        if (tenantB) await fetch(`${gw}/api/auth/tenants/${tenantB}`, { method: "DELETE", headers: auth }).catch(() => null);
      }
      return { status: verdict(f), findings: f, summary: `${checks} requisição(ões) em ${list.length} endpoint(s); isolamento comparado em ${compared} endpoint(s) com dados.`, metrics: { endpoints: list.length, requisicoes: checks, isolamentoComparado: compared } };
    },
  };
}

function trackedFiles(mod) {
  try { return execFileSync("git", ["-C", mod.path, "ls-files"], { encoding: "utf8" }).split("\n").filter(Boolean); } catch { return []; }
}

export { countBySeverity };
