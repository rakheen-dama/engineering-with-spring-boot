import { execFile } from "node:child_process";
import { readFileSync } from "node:fs";
import { setTimeout as sleep } from "node:timers/promises";
import { inPostgres } from "../support/cluster.ts";
import { K3D } from "../support/env.ts";
import { ask, say } from "./qa-books.ts";

// The independent QA: breaking parts from outside, and an audit of the shards of its own.

export const box = (s: string) => `showcase-top-k-${s.includes("#") ? s.replace("#", "-") : `${s}-1`}`;
export const docker = (args: string[], input?: string, ms = 60_000) => new Promise<string>((ok, no) => {
  const c = execFile("docker", args, { maxBuffer: 1 << 27, timeout: ms }, (e, out, err) => (e ? no(new Error(`docker ${args.slice(0, 2).join(" ")}: ${err.trim().slice(-300)}`)) : ok(out)));
  c.stdin!.on("error", () => {}); c.stdin!.end(input ?? "");
});
const act = (verb: string, ...more: string[]) => async (...services: string[]) => { say(`  ${verb} ${services.join(" and ")}`); await Promise.all(services.map((s) => docker([verb, ...more, box(s)]))); };
export const kill = act("kill"), start = act("start"), stop = act("stop", "-t", "30"), freeze = act("pause"), thaw = act("unpause");
/** So little of a CPU from now on (compose: 1, Redis 0.5). */
export const slow = (s: string, cpus: number) => { say(`  ${s} gets ${cpus} CPU`); return docker(["update", "--cpus", String(cpus), box(s)]); };
const PSQL = ["psql", "-U", "postgres", "-XqAt", "-F", " ", "-v", "ON_ERROR_STOP=1", "-d"];
export const psql = (db: string, sql: string) => (K3D ? inPostgres([...PSQL, db], sql, 60) : docker(["exec", "-i", box("postgres"), ...PSQL, db], sql));
export async function close(n: number) {
  say(`  close shard ${n}`);
  await psql("postgres", `ALTER DATABASE loans_${n} WITH ALLOW_CONNECTIONS false;`);
  await psql("postgres", `SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = 'loans_${n}';`);
}
export async function open(n: number) {
  say(`  open shard ${n}`);
  for (let i = 0; ; i++) try { return void (await psql("postgres", `ALTER DATABASE loans_${n} WITH ALLOW_CONNECTIONS true;`)); } catch (e) { if (i > 30) throw e; await sleep(1000); }
}
/** Out of the network its neighbours are on, and back under its names. */
export const cut = (s: string, net = "product") => { say(`  cut ${s} off ${net}`); return docker(["network", "disconnect", `showcase-top-k_${net}`, box(s)]); };
export const join = (s: string, net = "product") => { say(`  join ${s} to ${net}`); return docker(["network", "connect", "--alias", s, ...(s === "gateway" ? ["--alias", "gateway-internal"] : []), `showcase-top-k_${net}`, box(s)]); };

export const ready = async () => { const a = await ask("GET", "/api/system/health", { ms: 5000 }); return a.status === 200 && a.body?.status === "UP"; };
export async function until(ms: number, what: string, fn: () => Promise<unknown>) {
  for (const end = Date.now() + ms; ; await sleep(300)) { if (await fn().catch(() => false)) return; if (Date.now() > end) throw new Error(`not within ${ms / 1000} s: ${what}`); }
}
export const standing = async () => new Map((await docker(["ps", "-a", "--filter", "label=com.docker.compose.project=showcase-top-k", "--format", "{{.Names}}"])).trim().split("\n").map((n) => [n, ""]));
export async function state() {
  const names = [...(await standing()).keys()];
  return new Map((await docker(["inspect", "-f", "{{.Name}} {{.State.Status}} {{.RestartCount}} {{.State.OOMKilled}}", ...names])).trim().split("\n").map((l) => { const [n, ...r] = l.slice(1).split(" "); return [n, r.join(" ")] as const; }));
}

const opening = new Map(readFileSync(new URL("../../contracts/data/opening.csv", import.meta.url), "utf8").trim().split(/\r?\n/).slice(1).map((l) => [l.split(",")[0], Number(l.split(",")[1])]));
/** The shards' own books, in London's winter (UTC). `ever`: what these titles must have, and nothing else with their prefix. */
export async function audit(ever?: { prefix: string; counts: Map<string, number> }): Promise<string[]> {
  const wrong: string[] = [], where = new Map<string, number>(), found = new Map<string, number>();
  await Promise.all([0, 1, 2, 3].map(async (n) => {
    const bad = async (what: string, sql: string) => { const rows = (await psql(`loans_${n}`, `SET timezone='UTC'; ${sql};`)).trim(); if (rows) wrong.push(`shard ${n}, ${what}: ${rows.split("\n").slice(0, 4).join(" | ")}`); };
    const pair = (a: string, b: string, keys: string) => `SELECT * FROM (${a}) a FULL JOIN (${b}) b USING (${keys}) WHERE a.n IS DISTINCT FROM b.n LIMIT 5`;
    await bad("the last hour isn't its minutes", pair("SELECT title_id, loans n FROM loans_last_hour", "SELECT title_id, sum(loans) n FROM loans_by_minute, window_position w WHERE loans_by_minute.minute BETWEEN w.minute - interval '59 minutes' AND w.minute GROUP BY 1", "title_id"));
    await bad("minute totals", pair("SELECT minute s, sum(loans) n FROM loans_by_minute GROUP BY 1", "SELECT start s, loans n FROM window_totals WHERE kind='minute' AND loans<>0 AND start >= (SELECT min(minute) FROM loans_by_minute)", "s"));
    await bad("hour totals", pair("SELECT hour s, sum(loans) n FROM loans_by_hour GROUP BY 1", "SELECT start s, loans n FROM window_totals WHERE kind='hour' AND loans<>0", "s"));
    await bad("day totals", pair("SELECT day s, sum(loans) n FROM loans_by_day GROUP BY 1", "SELECT start s, loans n FROM window_totals WHERE kind='day' AND loans<>0", "s"));
    await bad("month totals", pair("SELECT month s, sum(loans) n FROM loans_by_month GROUP BY 1", "SELECT start s, loans n FROM window_totals WHERE kind='month' AND loans<>0", "s"));
    await bad("days aren't their hours", pair("SELECT title_id, day s, sum(loans) n FROM loans_by_day GROUP BY 1,2", "SELECT title_id, date_trunc('day', hour) s, sum(loans) n FROM loans_by_hour GROUP BY 1,2", "title_id, s"));
    await bad("months aren't their days", pair("SELECT title_id, month s, sum(loans) n FROM loans_by_month GROUP BY 1,2", "SELECT title_id, date_trunc('month', day) s, sum(loans) n FROM loans_by_day GROUP BY 1,2", "title_id, s"));
    await bad("the tally isn't what months have", "SELECT t.loans, (SELECT sum(loans) FROM loans_by_month) FROM tallies t WHERE t.loans IS DISTINCT FROM (SELECT coalesce(sum(loans),0) FROM loans_by_month)");
    await bad("more came in later than there are", "SELECT kind, start, loans, came_in_later FROM window_totals WHERE came_in_later > loans OR loans < 0");
    await bad("rows with nothing", "SELECT 'hour', title_id FROM loans_last_hour WHERE loans < 1 UNION ALL SELECT 'ever', title_id FROM loans_ever WHERE loans < 1");
    await bad("set aside", "SELECT * FROM set_aside LIMIT 3");
    await bad("gaps", "SELECT * FROM gaps LIMIT 3");
    await bad("a mark in the future", "SELECT partition, counted_up_to FROM positions WHERE counted_up_to > now()");
    await bad("another shard's partition", `SELECT partition FROM positions WHERE partition % 4 <> ${n}`);
    for (const line of (await psql(`loans_${n}`, "SELECT title_id, e.loans, coalesce((SELECT sum(m.loans) FROM loans_by_month m WHERE m.title_id = e.title_id), 0) FROM loans_ever e;")).trim().split("\n")) {
      const [id, all, months] = [line.split(" ")[0], ...line.split(" ").slice(1).map(Number)] as [string, number, number];
      if (all - months !== (opening.get(id) ?? 0)) wrong.push(`shard ${n}: ${id} has ${all} ever, ${months} in months, opening ${opening.get(id) ?? 0}`);
      if (where.has(id)) wrong.push(`${id} is on shards ${where.get(id)} and ${n}`);
      where.set(id, n);
      if (ever && id.startsWith(ever.prefix)) found.set(id, all);
    }
  }));
  if (ever) for (const id of new Set([...found.keys(), ...ever.counts.keys()])) if (found.get(id) !== ever.counts.get(id)) wrong.push(`in the shards ${id} has ${found.get(id)}, handed in ${ever.counts.get(id)}`);
  return wrong;
}
