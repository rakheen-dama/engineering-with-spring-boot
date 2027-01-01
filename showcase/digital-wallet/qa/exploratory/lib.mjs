// Shared by the exploratory scripts: callers, SQL, docker, and the audit of the books against the network's own records.
// Run them from qa/ with the app up: node exploratory/<name>.mjs
import { execFile, execFileSync } from "node:child_process";
import { promisify } from "node:util";
import { inPostgres } from "../support/cluster.ts";
import { BASE_URL, K3D } from "../support/env.ts";

export const PROJECT = "showcase-digital-wallet";
const run = promisify(execFile);
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
export const container = (name) => `${PROJECT}-${name}-1`;
export const docker = async (...args) => {
  if (K3D) throw new Error(`this script knows compose only: docker ${args.join(" ")}`);
  return run("docker", args, { maxBuffer: 1 << 29 }).then((r) => r.stdout);
};

/** Rows as objects, as the database's administrator. */
export function sql(database, query) {
  const psql = ["psql", "-U", "postgres", "-d", database, "-XqAt", "-v", "ON_ERROR_STOP=1", "-c", `SELECT coalesce(json_agg(q), '[]') FROM (${query}) q`];
  const out = execFileSync(...(K3D ? ["kubectl", inPostgres(...psql)] : ["docker", ["exec", container("postgres"), ...psql]]), { encoding: "utf8", maxBuffer: 1 << 29 });
  return JSON.parse(out);
}

/** One call. A connection that fails is an answer too: status 0. */
export async function http(method, path, { as, key, body, timeout = 30_000 } = {}) {
  const started = Date.now();
  const headers = { ...(as && { "X-Acting-As": as }), ...(key && { "Idempotency-Key": key }), ...(body && { "Content-Type": "application/json" }) };
  try {
    const r = await fetch(BASE_URL + path, { method, headers, body: body && JSON.stringify(body), signal: AbortSignal.timeout(timeout) });
    const text = await r.text();
    let json = null;
    try { json = JSON.parse(text); } catch { /* not JSON */ }
    return { status: r.status, code: json?.code ?? null, json, text, retryAfter: Number(r.headers.get("Retry-After") ?? 0), ms: Date.now() - started };
  } catch (e) {
    return { status: 0, code: e.cause?.code ?? e.name, json: null, text: "", retryAfter: 0, ms: Date.now() - started };
  }
}

let failed = 0;
export function check(ok, what, detail = "") {
  if (!ok) failed++;
  console.log(`${ok ? "ok  " : "FAIL"} ${what}${detail === "" ? "" : `: ${typeof detail === "string" ? detail : JSON.stringify(detail)}`}`);
  return ok;
}
export const finish = () => { console.log(failed ? `\n${failed} check(s) failed` : "\nall checks passed"); process.exit(failed ? 1 : 0); };
export const tally = (list) => Object.entries(list.reduce((t, k) => ({ ...t, [k]: (t[k] ?? 0) + 1 }), {})).map(([k, n]) => `${n}× ${k}`).join(", ");

export async function until(what, seconds, fn, every = 500) {
  const started = Date.now();
  for (;;) {
    let v;
    try { v = await fn(); } catch { /* not yet */ }
    if (v) return { v, took: (Date.now() - started) / 1000 };
    if (Date.now() - started > seconds * 1000) { check(false, `within ${seconds} s: ${what}`); return { v: null, took: null }; }
    await sleep(every);
  }
}
export const healthy = () => until("every service UP", 120, async () => (await http("GET", "/api/system/health", { timeout: 5000 })).json?.status === "UP", 250);

const OPEN = "('pending','requested','on_hold','sent','unconfirmed')";
export const outboxWaiting = () => sql("wallet", "SELECT count(*) n FROM outbox WHERE sent_at IS NULL")[0].n;
/** Nothing is under way: no open top-up or cash-out, an empty outbox, and everybody has been told. */
export const settled = (seconds = 180) => until("nothing open, the outbox empty, everybody told", seconds, () =>
  sql("funding", `SELECT (SELECT count(*) FROM top_ups WHERE status IN ${OPEN}) + (SELECT count(*) FROM cash_outs WHERE status IN ${OPEN}) n`)[0].n === 0
  && outboxWaiting() === 0
  && sql("notification", "SELECT count(*) n FROM notifications")[0].n === sql("wallet", "SELECT count(*) n FROM movements")[0].n, 1000);

/** The books, from the tables themselves and as the operator's "Check now" has them. */
export async function audit(title) {
  console.log(`\n== ${title}`);
  const [ledger] = sql("wallet", `SELECT (SELECT count(*) FROM movements) movements,
    (SELECT coalesce(sum(amount), 0) FROM entries) entries, (SELECT coalesce(sum(amount), 0) FROM balances) total,
    (SELECT count(*) FROM (SELECT movement_id FROM entries GROUP BY 1 HAVING sum(amount) <> 0) x) unbalanced,
    (SELECT count(*) FROM movements m WHERE NOT EXISTS (SELECT 1 FROM entries e WHERE e.movement_id = m.id)) empty,
    (SELECT count(*) FROM (SELECT b.account_id, b.part FROM balances b LEFT JOIN entries e USING (account_id, part) GROUP BY b.account_id, b.part, b.amount HAVING b.amount <> coalesce(sum(e.amount), 0)) x) differing`);
  check([ledger.entries, ledger.total, ledger.unbalanced, ledger.empty, ledger.differing].every((n) => n === 0), "the ledger adds up", ledger);
  for (const [theirs, ours, done, booked] of [["charges", "top_ups", "succeeded", "credited"], ["payouts", "cash_outs", "paid", "paid"]]) {
    const network = sql("outside", `SELECT reference, amount, status FROM ${theirs}`);
    const twice = network.length - new Set(network.map((n) => n.reference)).size;
    const there = new Map(network.filter((n) => n.status === done).map((n) => [n.reference, n.amount]));
    const here = new Map(sql("funding", `SELECT id, amount FROM ${ours} WHERE status = '${booked}'`).map((o) => [o.id, o.amount]));
    const waiting = new Set(sql("funding", `SELECT id FROM ${ours} WHERE status = 'needs_person'`).map((o) => o.id));
    const off = [...new Set([...there.keys(), ...here.keys()])].filter((id) => there.get(id) !== here.get(id) && !waiting.has(id));
    check(!twice && !off.length, `${theirs} there = ${ours} here`, `${there.size} and ${here.size}, ${twice} twice, ${off.length} differ${off.length ? ` ${off.slice(0, 5)}` : ""}, ${waiting.size} for a person`);
  }
  const books = { ledger: await http("POST", "/api/books/ledger", { as: "operator" }), network: await http("POST", "/api/books/network", { as: "operator" }) };
  check(books.ledger.json?.addsUp === true, "Books: the ledger adds up", books.ledger.status === 200 ? `${books.ledger.json.movements} movements in ${books.ledger.ms} ms` : `${books.ledger.status} ${books.ledger.code}`);
  check(books.network.json?.agrees === true && books.network.json.unexplained === 0, "Books: we agree with the network", books.network.status === 200 ? `unexplained ${books.network.json.unexplained}, on hold ${JSON.stringify(books.network.json.onHold)}` : `${books.network.status} ${books.network.code}`);
}

/** Memory in use per container, once a second or so: the peak of each, and its limit. */
export function watchMemory() {
  const peak = {};
  let on = true;
  const loop = (async () => {
    while (on) {
      for (const line of (await docker("stats", "--no-stream", "--format", "{{.Name}} {{.MemUsage}} {{.CPUPerc}}")).split("\n").filter((l) => l.startsWith(PROJECT))) {
        const [name, used, , limit, cpu] = line.split(" ");
        const mib = parseFloat(used) * (used.endsWith("GiB") ? 1024 : 1), p = (peak[name.slice(PROJECT.length + 1, -2)] ??= { start: mib, peak: 0, limit, cpu: 0 });
        p.now = mib; p.peak = Math.max(p.peak, mib); p.cpu = Math.max(p.cpu, parseFloat(cpu));
      }
    }
  })();
  return async () => {
    on = false; await loop;
    console.log("\nmemory (MiB): at the start / peak / at the end, of the limit; busiest CPU");
    for (const [name, p] of Object.entries(peak).sort()) console.log(`  ${name.padEnd(21)} ${p.start.toFixed(0)} / ${p.peak.toFixed(0)} / ${p.now.toFixed(0)} of ${p.limit}; ${p.cpu.toFixed(0)}%`);
    console.log(`  total at the end ${(Object.values(peak).reduce((t, p) => t + p.now, 0) / 1024).toFixed(2)} GiB`);
  };
}
