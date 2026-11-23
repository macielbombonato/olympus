// Shared helpers for the quality + security battery (no dependencies, Node >= 20).
import { spawn } from "node:child_process";
import { createWriteStream, existsSync, mkdirSync, readFileSync, readdirSync, statSync } from "node:fs";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";

export const HERE = dirname(fileURLToPath(import.meta.url));
export const ROOT = resolve(HERE, "..", "..");
export const REPORTS = join(ROOT, "quality", "reports");
export const BATTERY_DIR = join(REPORTS, "battery");
export const TOOLS = process.env.BATTERY_TOOLS_DIR || join(ROOT, ".tmp", "tools");

export const SEV = ["CRITICAL", "HIGH", "MEDIUM", "LOW", "INFO"];
export const sevRank = (s) => {
  const i = SEV.indexOf(String(s || "").toUpperCase());
  return i < 0 ? SEV.length : i;
};

/** Maps tool-specific severities to CRITICAL|HIGH|MEDIUM|LOW|INFO. */
export function normSeverity(s) {
  switch (String(s || "").toUpperCase()) {
    case "CRITICAL": return "CRITICAL";
    case "ERROR": case "HIGH": return "HIGH";
    case "WARNING": case "MEDIUM": case "MODERATE": return "MEDIUM";
    case "LOW": return "LOW";
    default: return "INFO";
  }
}

export function toolEnv() {
  const home = join(TOOLS, "home");
  mkdirSync(home, { recursive: true });
  return {
    PATH: [join(TOOLS, "bin"), join(TOOLS, "pytools", "bin"), process.env.PATH].join(":"),
    SEMGREP_SEND_METRICS: "off",
    OSV_SCANNER_LOCAL_DB_CACHE_DIRECTORY: join(TOOLS, "osv-db"),
    NO_COLOR: "1",
  };
}

/**
 * Runs a shell command, streaming combined output to `logFile`.
 * Resolves with { code, signal, timedOut, out } where `out` is the last ~200 KB.
 */
export function exec(cmd, { cwd = ROOT, env = {}, timeoutMs = 600_000, logFile } = {}) {
  return new Promise((done) => {
    if (logFile) mkdirSync(dirname(logFile), { recursive: true });
    const stream = logFile ? createWriteStream(logFile) : null;
    stream?.write(`$ ${cmd}\n# cwd: ${cwd}\n\n`);
    const child = spawn("bash", ["-c", cmd], { cwd, env: { ...process.env, ...toolEnv(), ...env }, detached: true });
    let out = "";
    let timedOut = false;
    const onData = (d) => {
      stream?.write(d);
      out += d.toString();
      if (out.length > 400_000) out = out.slice(-200_000);
    };
    child.stdout.on("data", onData);
    child.stderr.on("data", onData);
    const timer = setTimeout(() => {
      timedOut = true;
      try { process.kill(-child.pid, "SIGKILL"); } catch { /* already gone */ }
    }, timeoutMs);
    child.on("close", (code, signal) => {
      clearTimeout(timer);
      stream?.write(`\n# exit=${code} signal=${signal ?? ""}${timedOut ? " (timeout)" : ""}\n`);
      stream?.end();
      done({ code: code ?? 128, signal, timedOut, out });
    });
  });
}

export const readJson = (p, fallback = null) => {
  try { return JSON.parse(readFileSync(p, "utf8")); } catch { return fallback; }
};

export function walk(dir, { skip = ["node_modules", ".git", "target", ".tmp", "dist", "coverage", "reports"], match } = {}) {
  const found = [];
  if (!existsSync(dir)) return found;
  const visit = (d) => {
    for (const name of readdirSync(d)) {
      if (skip.includes(name)) continue;
      const p = join(d, name);
      let st;
      try { st = statSync(p); } catch { continue; }
      if (st.isDirectory()) visit(p);
      else if (!match || match(p)) found.push(p);
    }
  };
  visit(dir);
  return found;
}

/** Walks including build output directories (e.g. target/surefire-reports). */
export const walkAll = (dir, match) => walk(dir, { skip: ["node_modules", ".git", ".tmp"], match });

export const rel = (p, base = ROOT) => relative(base, p) || ".";

export function verdict(findings, threshold = "HIGH") {
  const t = sevRank(threshold);
  if (findings.some((f) => sevRank(f.severity) <= t)) return "FAIL";
  if (findings.some((f) => sevRank(f.severity) < sevRank("INFO"))) return "WARN";
  return "PASS";
}

export function countBySeverity(findings) {
  const c = Object.fromEntries(SEV.map((s) => [s, 0]));
  for (const f of findings) c[normSeverity(f.severity)] += 1;
  return c;
}

export const have = (bin) => existsSync(join(TOOLS, "bin", bin)) || existsSync(join(TOOLS, "pytools", "bin", bin));

/** Scan credentials: environment first, then the gitignored quality/security/runtime/.env. Never logged. */
export function scanCreds() {
  const env = { ...process.env };
  const file = join(ROOT, "quality", "security", "runtime", ".env");
  if (existsSync(file)) {
    for (const line of readFileSync(file, "utf8").split("\n")) {
      const m = /^\s*([A-Za-z_]\w*)\s*=\s*(.*?)\s*$/.exec(line);
      if (m && env[m[1]] === undefined) env[m[1]] = m[2].replace(/^["']|["']$/g, "");
    }
  }
  return env.OLYMPUS_SCAN_USER && env.OLYMPUS_SCAN_PASSWORD
    ? { username: env.OLYMPUS_SCAN_USER, password: env.OLYMPUS_SCAN_PASSWORD, tenant: env.OLYMPUS_SCAN_TENANT || "" }
    : null;
}

export async function gatewayLogin(gateway, creds) {
  const body = { username: creds.username, password: creds.password, ...(creds.tenant ? { tenant: creds.tenant } : {}) };
  const res = await fetch(`${gateway}/api/auth/auth/login`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body), signal: AbortSignal.timeout(15000) });
  const json = await res.json().catch(() => ({}));
  return json.accessToken || null;
}
