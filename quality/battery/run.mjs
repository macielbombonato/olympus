#!/usr/bin/env node
// Full quality + security battery with an HTML report.
//
//   node quality/battery/run.mjs --label v1                       # everything that can run on this machine
//   node quality/battery/run.mjs --label v2 --compare v1          # re-run and show before/after
//   node quality/battery/run.mjs --label v1 --only java-tests,rt-headers      # subset (ids, comma separated)
//   node quality/battery/run.mjs --label v1 --skip-modules --skip-runtime
//   node quality/battery/run.mjs --report-only --label v1         # rebuild the HTML from stored results
//
// Options / env:
//   --modules name=path[,name=path]   module repositories to validate (default: BATTERY_MODULES or ../olympus-*)
//   --mvn "<cmd>"                     Maven command (default: BATTERY_MVN or "mvn -B")
//   --java-root DIR                   directory where Maven runs (default: the working tree; BATTERY_JAVA_ROOT)
//   --frontend URL --gateway URL      running stack (default http://localhost:3000 / http://localhost:8088)
// Output: quality/reports/battery/<label>/{results.json,logs/*} and
//         quality/reports/battery/olympus-quality-security-report-<label>.html
// Tools that are not installed, need Docker, or are blocked by endpoint security are reported as such — never as failures.
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";
import { moduleChecks, platformChecks } from "./checks.mjs";
import { BATTERY_DIR, ROOT, countBySeverity, exec, gatewayLogin, readJson, scanCreds, walkAll } from "./lib.mjs";
import { renderReport } from "./report.mjs";

const args = process.argv.slice(2);
const opt = (name, def) => {
  const i = args.indexOf(`--${name}`);
  return i >= 0 && args[i + 1] && !args[i + 1].startsWith("--") ? args[i + 1] : def;
};
const flag = (name) => args.includes(`--${name}`);

const label = opt("label", "v1");
const compare = opt("compare", "");
const only = opt("only", "").split(",").filter(Boolean);
const dir = join(BATTERY_DIR, label);
const logsDir = join(dir, "logs");
const work = join(ROOT, ".tmp", "battery", label);

if (flag("report-only")) {
  const res = readJson(join(dir, "results.json"));
  if (!res) { console.error(`no results for ${label}`); process.exit(2); }
  const cmp = compare ? readJson(join(BATTERY_DIR, compare, "results.json")) : null;
  const html = join(BATTERY_DIR, `olympus-quality-security-report-${label}.html`);
  writeFileSync(html, renderReport(res, cmp));
  console.log(html);
  process.exit(0);
}

const prior = flag("append") ? readJson(join(dir, "results.json"), null) : null;
if (!prior) rmSync(dir, { recursive: true, force: true });
if (!flag("append")) rmSync(work, { recursive: true, force: true });
mkdirSync(logsDir, { recursive: true });
mkdirSync(work, { recursive: true });

const mvn = opt("mvn", process.env.BATTERY_MVN || "mvn -B");
// Where Maven runs (tests, SDK install, dependency list). Default: the working tree. Use a clean checkout when the working tree
// holds unfinished work that does not compile yet.
const javaRoot = resolve(opt("java-root", process.env.BATTERY_JAVA_ROOT || ROOT));
const dockerOk = (await exec("docker info >/dev/null 2>&1", { timeoutMs: 20_000 })).code === 0;

// Secrets only from the environment or the gitignored runtime .env — never written to results or logs.
const runtimeEnv = {
  FRONTEND_URL: opt("frontend", process.env.FRONTEND_URL || "http://localhost:3000"),
  GATEWAY_URL: opt("gateway", process.env.GATEWAY_URL || "http://localhost:8088"),
};

// ---- modules ---------------------------------------------------------------------------------------------
function discoverModules() {
  const spec = opt("modules", process.env.BATTERY_MODULES || "");
  const pairs = spec
    ? spec.split(",").map((s) => s.split("="))
    : readdirSync(dirname(ROOT)).filter((n) => n.startsWith("olympus-")).map((n) => [n.replace(/^olympus-/, ""), join(dirname(ROOT), n)]);
  return pairs
    .filter(([, p]) => existsSync(join(p, "docker-compose.yml")))
    .map(([name, p]) => ({ name, path: resolve(p) }));
}

async function prepareModule(m) {
  m.work = join(work, "modules", m.name);
  mkdirSync(m.work, { recursive: true });
  await exec(`tar -C "${m.path}" --exclude=target --exclude=node_modules --exclude=.git --exclude=dist --exclude=.env -cf - . | tar -xf - -C "${m.work}"`);
  m.gitDir = existsSync(join(m.path, ".git")) ? m.path : null;
  m.hasPom = existsSync(join(m.work, "pom.xml"));
  m.npmDirs = walkAll(m.work, (p) => basename(p) === "package-lock.json").map((p) => dirname(p).slice(m.work.length + 1) || ".");
  m.composeFiles = walkAll(m.path, (p) => /docker-compose[^/]*\.yml$/.test(p) && dirname(p) === m.path);
  if (m.gitDir) {
    m.commit = (await exec(`git -C "${m.path}" rev-parse --short HEAD`)).out.trim();
  }
  return m;
}

const ctx = {
  label, work, dockerOk, mvn, runtimeEnv, javaRoot,
  log: (id) => join(logsDir, `${id}.log`),
  async runScript(id, script) {
    const r = await exec(`bash "${script}"`, { logFile: join(logsDir, `${id}.log`), timeoutMs: 3_600_000 });
    return { status: r.code === 0 ? "PASS" : r.code === 1 ? "FAIL" : "ERROR", summary: `${script} terminou com exit ${r.code}.`,
      findings: r.code === 1 ? [{ severity: "HIGH", title: "Achados acima do limite (ver log)", location: script, detail: r.out.slice(-400) }] : [] };
  },
};

// Active modules = registered in the registry of the running stack (matched by the compose baseUrl).
async function registeredModules() {
  const creds = scanCreds();
  if (!creds) return null;
  try {
    const token = await gatewayLogin(runtimeEnv.GATEWAY_URL, creds);
    if (!token) return null;
    const res = await fetch(`${runtimeEnv.GATEWAY_URL}/api/registry/modules`, { headers: { Authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(15000) });
    return res.ok ? await res.json() : null;
  } catch { return null; }
}

let modules = [];
const skippedModules = [];
if (!flag("skip-modules")) {
  const registry = await registeredModules();
  for (const m of discoverModules()) {
    const compose = existsSync(join(m.path, "docker-compose.yml")) ? readFileSync(join(m.path, "docker-compose.yml"), "utf8") : "";
    const baseUrl = /OLYMPUS_MODULE_BASE_URL:\s*\$\{[^:}]+:-([^}\s]+)\}/.exec(compose)?.[1];
    const reg = registry && baseUrl ? registry.find((r) => r.baseUrl === baseUrl) : null;
    if (registry && !reg && !flag("all-modules")) {
      skippedModules.push({ name: m.name, path: m.path, reason: `não registrado na stack em execução (baseUrl ${baseUrl || "?"}) — módulo inativo` });
      continue;
    }
    m.registry = reg ? { key: reg.key, routePrefix: reg.routePrefix, health: reg.healthStatus, enabled: reg.enabled, version: reg.version } : null;
    modules.push(await prepareModule(m));
  }
}

// The module build needs the SDK in the local Maven repository.
if (modules.some((m) => m.hasPom) && (!only.length || only.some((o) => o.startsWith("mod-")))) {
  await exec(`${mvn} -q -pl platform/olympus-common,platform/olympus-module-sdk -am install -DskipTests -Djacoco.skip=true -Dsecurity.skip=true`, { cwd: javaRoot, logFile: join(logsDir, "_prepare-sdk.log"), timeoutMs: 900_000 });
}

let checks = platformChecks();
if (flag("skip-runtime")) checks = checks.filter((c) => !c.group.includes("execução"));
for (const m of modules) checks.push(...moduleChecks(m));
if (only.length) checks = checks.filter((c) => only.some((o) => c.id === o || c.id.startsWith(o)));

const results = prior ? prior.results.filter((r) => !checks.some((c) => c.id === r.id)) : [];
const started = prior ? new Date(prior.startedAt) : new Date();
const gitCommit = (await exec("git rev-parse --short HEAD", { cwd: ROOT })).out.trim();
const gitDirty = (await exec("git status --porcelain", { cwd: ROOT })).out.trim().length > 0;
const buildOutput = (done) => ({
  label, startedAt: started.toISOString(), finishedAt: done ? new Date().toISOString() : null, partial: !done, engine: dockerOk ? "docker+native" : "native",
  environment: { node: process.version, platform: `${process.platform}/${process.arch}`, dockerAvailable: dockerOk, gitCommit, gitDirty,
    frontend: runtimeEnv.FRONTEND_URL, gateway: runtimeEnv.GATEWAY_URL },
  modules: modules.length || !prior ? modules.map((m) => ({ name: m.name, path: m.path, commit: m.commit || null, hasPom: m.hasPom, registry: m.registry || null })) : prior.modules,
  skippedModules: skippedModules.length || !prior ? skippedModules : prior.skippedModules,
  preFixes: readJson(join(BATTERY_DIR, "prefixes.json"), []),
  runtimeNotes: readJson(join(BATTERY_DIR, "runtime-notes.json"), []),
  moduleHints: readJson(join(BATTERY_DIR, "module-hints.json"), {}),
  results,
});
for (const c of checks) {
  const t0 = Date.now();
  process.stdout.write(`▶ ${c.id.padEnd(34)} `);
  let r;
  try {
    r = await c.run(ctx);
  } catch (e) {
    r = { status: "ERROR", summary: `Exceção no runner: ${e.message}` };
  }
  const findings = r.findings || [];
  const res = {
    id: c.id, group: c.group, title: c.title, tool: c.tool, howTo: c.howTo, status: r.status, summary: r.summary || "",
    findings, counts: countBySeverity(findings), metrics: r.metrics || {}, tables: r.tables || [], notes: r.notes || [],
    durationMs: Date.now() - t0, log: existsSync(ctx.log(c.id)) ? `${label}/logs/${c.id}.log` : null,
  };
  results.push(res);
  writeFileSync(join(dir, "results.json"), JSON.stringify(buildOutput(false), null, 2));
  console.log(`${res.status.padEnd(8)} ${res.summary.slice(0, 110)}`);
}

const output = buildOutput(true);
writeFileSync(join(dir, "results.json"), JSON.stringify(output, null, 2));
const cmp = compare ? readJson(join(BATTERY_DIR, compare, "results.json")) : null;
const html = join(BATTERY_DIR, `olympus-quality-security-report-${label}.html`);
writeFileSync(html, renderReport(output, cmp));
console.log(`\nReport: ${html}`);
