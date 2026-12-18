// Exploratory (QA 2026-12-18): paying and re-holding within milliseconds of the deadline (waits out one hold, 2 min).
// 30 orders of 2 seats; around each deadline the owner pays and a rival holds the same seats, at offsets from -150 to
// +140 ms. A standing tier of 4 gets the same treatment, and one payment is made to wait for a lock across its deadline.
import { spawn } from "node:child_process";
import { books, call, check, done, event, hold, pay, sleep, sql, tally } from "./lib.mjs";
const T = Date.now().toString(36);
const at = (deadline, offset, f) => sleep(Math.max(0, deadline - Date.now() + offset)).then(f);

const e = await event("expiry race", 10, 20, 4);
const st = await hold(e, "alice", { standing: 4 });
const os = await Promise.all(Array.from({ length: 30 }, (_, i) => hold(e, `own-${T}-${i}`, { seats: [`${"ABCDEFGHIJ"[i % 10]}${Math.floor(i / 10) * 2 + 1}`, `${"ABCDEFGHIJ"[i % 10]}${Math.floor(i / 10) * 2 + 2}`] })));
const e2 = await event("blocked payment", 1, 4);
await sleep(6000);                                  // its deadline comes 6 s after the others
const late = await hold(e2, "alice", { seats: ["A1"] });
// The database's clock against this one: measured just before the deadline, on a warm connection, best of 10.
console.log("32 holds; waiting for the deadline");
await sleep(new Date(st.json.order.expiresAt).getTime() - Date.now() - 4000);
let skew = 0, best = Infinity;
for (let k = 0; k < 10; k++) {
  const t = Date.now(), server = new Date((await call("GET", `/api/events/${e}`)).json.serverTime).getTime(), trip = Date.now() - t;
  if (trip < best) { best = trip; skew = t + trip / 2 - server; }
}
console.log(`this computer's clock minus the database's: ${skew} ms (round trip ${best} ms)`);
const deadline = (r) => new Date(r.json.order.expiresAt).getTime() + skew;

const standing = Promise.all([at(deadline(st), -3, () => pay(st.json.order.id, "alice")), at(deadline(st), 0, async () => {
  let last; for (let k = 0; k < 25; k++) { last = await hold(e, "bob", { standing: 4 }); if (last.status === 201) break; await sleep(5); } return last;
})]);
const pairs = Promise.all(os.map(async (r, i) => {
  const { id, seats } = r.json.order, d = deadline(r), offset = (i - 15) * 10;
  const [p, h] = await Promise.all([at(d, offset, () => pay(id, `own-${T}-${i}`)), at(d, offset, async () => {
    let last;                                     // the rival keeps asking until told yes or the seat is sold
    for (let k = 0; k < 25; k++) { last = await hold(e, `riv-${T}-${i}`, { seats }); if (last.status === 201) break; await sleep(5); }
    return last;
  })]);
  return { p, h };
}));
const [sp, sh] = await standing, results = await pairs;
check("standing: paid or held again, not both", (sp.status === 200) !== (sh.status === 201), tally([sp, sh]));
check("owners were told paid or hold-expired", results.every(({ p }) => p.status === 200 || p.code === "hold-expired"), tally(results.map((x) => x.p)));
check("rivals", results.every(({ h }) => h.status === 201 || h.code === "seat-taken"), tally(results.map((x) => x.h)));
check("both outcomes happened (the race straddled the deadline)", new Set(results.map(({ p }) => p.status)).size === 2);
check("never both, never neither", results.every(({ p, h }) => (p.status === 200) !== (h.status === 201)));
await books(e, "expiry race");

// A payment sent before its deadline that gets its lock only after it.
const fresh = late, d = deadline(fresh);
await sleep(d - Date.now() - 1500);
const lock = spawn("docker", ["exec", "showcase-contention-postgres-1", "psql", "-U", "postgres", "-d", "frontrow", "-c",
  `BEGIN; SELECT 1 FROM seats WHERE order_id='${fresh.json.order.id}' FOR UPDATE; SELECT pg_sleep(2.2); COMMIT`]);
const unlocked = new Promise((r) => lock.on("exit", r));
await sleep(700);
const sent = d - Date.now();
const p = await pay(fresh.json.order.id, "alice");
check(`a payment sent ${sent} ms before its deadline, answered ${Date.now() - d} ms after it: hold-expired`, p.code === "hold-expired", tally([p]));
await unlocked;
check("no ticket", sql(`SELECT count(*) FROM tickets WHERE order_id='${fresh.json.order.id}'`)[0][0] === "0");
await books(e2, "blocked payment");
done();
