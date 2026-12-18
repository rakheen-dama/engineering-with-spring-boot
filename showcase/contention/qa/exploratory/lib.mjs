// Shared by the exploratory scripts (QA 2026-12-18): API calls, a question to the database itself, and the check that
// the app's own verdict (/stats) and rows counted by SQL agree.
import { execFileSync } from "node:child_process";

export const B = process.env.BASE_URL ?? "http://localhost:31100";
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export async function call(method, path, body, raw) {
  const r = await fetch(B + path, {
    method, headers: body === undefined && raw === undefined ? {} : { "content-type": "application/json" },
    body: raw ?? (body === undefined ? undefined : JSON.stringify(body)),
  });
  const text = await r.text();
  let json = null;
  try { json = JSON.parse(text); } catch { /* not JSON */ }
  return { status: r.status, json, text, type: r.headers.get("content-type"), trace: r.headers.get("x-trace-id"), code: json?.code };
}
export const event = async (name, rows, seatsPerRow, standing = 0) =>
  (await call("POST", "/api/events", { name: `QA ${name} ${Date.now().toString(36)}`, rows, seatsPerRow, standing })).json.id;
export const hold = (id, buyer, what) => call("POST", `/api/events/${id}/holds`, { buyer, ...what });
export const pay = (order, buyer) => call("POST", `/api/orders/${order}/pay`, { buyer });
export const release = (order, buyer) => call("POST", `/api/orders/${order}/release`, { buyer });

export const tally = (answers) => {
  const t = {};
  for (const a of answers) { const k = a.code ? `${a.status} ${a.code}` : String(a.status); t[k] = (t[k] ?? 0) + 1; }
  return t;
};

/** One SQL statement in the app's database, as rows of text: through docker locally, kubectl on k3d (QA_ENV=k3d). */
export function sql(q) {
  const psql = ["psql", "-U", "postgres", "-d", "frontrow", "-AtF", "|", "-c", q];
  const [cmd, args] = process.env.QA_ENV === "k3d" ? ["kubectl", [...kube, "exec", "contention-pg-1", "-c", "postgres", "--", ...psql]]
    : ["docker", ["exec", "showcase-contention-postgres-1", ...psql]];
  return execFileSync(cmd, args, { encoding: "utf8", stdio: ["ignore", "pipe", "inherit"] }).trim().split("\n").filter(Boolean).map((l) => l.split("|"));
}
export const kube = ["--context", process.env.KUBE_CONTEXT ?? "k3d-showcase", "-n", "showcase-contention"];
export const kubectl = (...args) => execFileSync("kubectl", [...kube, ...args], { encoding: "utf8" }).trim();

let failures = 0;
export function check(what, ok, seen = "") {
  console.log(`${ok ? "ok  " : "FAIL"} ${what}${seen === "" ? "" : `: ${typeof seen === "string" ? seen : JSON.stringify(seen)}`}`);
  if (!ok) failures++;
  return ok;
}
export const done = () => { console.log(failures ? `${failures} check(s) failed` : "all checks passed"); process.exitCode = failures ? 1 : 0; };

/** The books from the rows themselves, and /stats next to them. */
export async function books(id, label = "books") {
  const [r] = sql(`SELECT
    (SELECT count(*) FROM seats WHERE event_id=${id} AND status='sold'),
    (SELECT count(*) FROM seats WHERE event_id=${id} AND status='available' AND reserved_until > now()),
    (SELECT count(*) FROM tickets WHERE event_id=${id} AND seat_id IS NOT NULL),
    (SELECT count(*) FROM (SELECT seat_id FROM tickets WHERE event_id=${id} AND seat_id IS NOT NULL GROUP BY 1 HAVING count(*)>1) x),
    (SELECT count(*) FROM tickets WHERE event_id=${id} AND seat_id IS NULL),
    coalesce((SELECT on_hand FROM standing_tiers WHERE event_id=${id}),0),
    coalesce((SELECT stock FROM standing_tiers WHERE event_id=${id}),0),
    (SELECT count(*) FROM reservation_units u JOIN standing_tiers t ON t.id=u.tier_id WHERE t.event_id=${id}),
    (SELECT coalesce(sum(standing_quantity),0) FROM orders WHERE event_id=${id} AND status='held' AND expires_at>now()),
    (SELECT count(*) FROM orders o WHERE event_id=${id} AND status='paid' AND cardinality(seat_labels)+standing_quantity <> (SELECT count(*) FROM tickets WHERE order_id=o.id)),
    (SELECT count(*) FROM orders o JOIN tickets t ON t.order_id=o.id WHERE o.event_id=${id} AND o.status<>'paid'),
    (SELECT coalesce(max(n),0) FROM (SELECT sum(cardinality(seat_labels)+standing_quantity) n FROM orders WHERE event_id=${id} AND (status='paid' OR status='held' AND expires_at>now()) GROUP BY buyer) y),
    (SELECT count(*) FROM seats s JOIN orders o ON o.id=s.order_id WHERE s.event_id=${id} AND s.status='sold' AND o.status<>'paid')`);
  const [sold, held, seatTickets, twice, standingTickets, onHand, stock, pool, standingHeld, shortPaid, unpaidTickets, most, soldUnpaid] = r.map(Number);
  const s = (await call("GET", `/api/events/${id}/stats`)).json;
  const row = { sold, held, seatTickets, twice, standingTickets, onHand, stock, pool, standingHeld, mostPerBuyer: most };
  check(`${label}: SQL adds up`, twice === 0 && sold === seatTickets && onHand + standingTickets === stock && pool + standingHeld <= onHand
    && shortPaid === 0 && unpaidTickets === 0 && soldUnpaid === 0 && most <= 4, row);
  check(`${label}: /stats agrees with SQL`, s.ok && s.seats.sold === sold && s.seats.held === held && s.seats.tickets === seatTickets && s.seats.soldTwice === twice
    && s.standing.tickets === standingTickets && s.standing.onHand === onHand && s.standing.held === standingHeld && s.standing.pool === pool, s.problems);
  return row;
}
