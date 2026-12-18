// Exploratory (QA 2026-12-18): races that would hurt a ticketing site, fired at the API at once, each checked against
// the rows in the database (lib.mjs `books`). node races.mjs  (about 10 s)
import { books, call, check, done, event, hold, pay, release, sql, tally } from "./lib.mjs";
const all = (n, f) => Promise.all(Array.from({ length: n }, (_, i) => f(i)));
const T = Date.now().toString(36);

// 1. One order, 30 pays at once
let e = await event("double pay", 2, 10, 10);
let o = (await hold(e, "alice", { seats: ["A1", "A2"], standing: 2 })).json.order.id;
let a = await all(30, () => pay(o, "alice"));
check("30 pays of one order: all 200", a.every((x) => x.status === 200), tally(a));
check("the same 4 tickets in every answer", new Set(a.map((x) => x.json.order.tickets.map((t) => t.id).join())).size === 1 && a[0].json.order.tickets.length === 4);
await books(e, "double pay");

// 2. Pay racing release, 40 orders, 3 of each per order
e = await event("pay vs release", 10, 20, 40);
const orders = await all(40, (i) => hold(e, `pr-${T}-${i}`, { seats: [`${"ABCDEFGHIJ"[i % 10]}${Math.floor(i / 10) * 2 + 1}`, `${"ABCDEFGHIJ"[i % 10]}${Math.floor(i / 10) * 2 + 2}`], standing: 1 }));
check("40 holds taken", orders.every((x) => x.status === 201), tally(orders));
let paid = 0, gone = 0, odd = 0;
await all(40, async (i) => {
  const id = orders[i].json.order.id, who = `pr-${T}-${i}`;
  const r = await all(6, (k) => (k % 2 ? pay : release)(id, who));
  const ps = r.filter((_, k) => k % 2), rs = r.filter((_, k) => !(k % 2));
  if (ps.every((x) => x.status === 200) && rs.every((x) => x.code === "already-paid")) paid++;
  else if (rs.every((x) => x.status === 200) && ps.every((x) => x.code === "hold-released")) gone++;
  else { odd++; console.log("  mixed", tally(ps), tally(rs)); }
});
check("every order is paid or released, never both", odd === 0, { paid, released: gone });
const b2 = await books(e, "pay vs release");
check("sold = 2 x paid", b2.sold === 2 * paid && b2.standingTickets === paid);

// 3. The limit split between seats, best available and standing, two dozen requests at once, as one buyer
e = await event("split limit", 5, 10, 50);
a = await all(24, (i) => hold(e, "carol", [{ seats: [`A${i % 10 + 1}`] }, { bestAvailable: 2 }, { standing: 1 }, { seats: [`B${i % 10 + 1}`], standing: 1 }][i % 4]));
check("split limit: no 5xx", a.every((x) => x.status < 500), tally(a));
const b3 = await books(e, "split limit");
check("carol holds exactly 4", b3.mostPerBuyer === 4, b3.mostPerBuyer);
// ... and paying one hold while taking another
const mine = a.filter((x) => x.status === 201).map((x) => x.json.order.id);
a = await Promise.all([...mine.map((id) => pay(id, "carol")), ...Array.from({ length: 10 }, () => hold(e, "carol", { standing: 1 }))]);
check("paying and holding more: still refused", tally(a)["422 limit-reached"] === 10, tally(a));
await books(e, "split limit, paid");

// 4. Overlapping pairs in opposite orders, named next to best available next to standing
e = await event("overlap", 2, 10, 6);
a = await all(60, (i) => hold(e, `ov-${T}-${i}`, i % 3 === 0 ? { bestAvailable: 2 } : i % 3 === 1 ? { seats: [`A${i % 9 + 2}`, `A${i % 9 + 1}`] } : { seats: [`B${i % 10 + 1}`], standing: 1 }));
check("overlapping holds: only 201 and 409", a.every((x) => x.status === 201 || x.status === 409), tally(a));
await books(e, "overlap, held");
await Promise.all(a.map((x, i) => (x.status === 201 ? pay(x.json.order.id, `ov-${T}-${i}`) : null)));
await books(e, "overlap, paid");

// 5. Somebody else's order
e = await event("not yours", 2, 5);
o = (await hold(e, "alice", { seats: ["A1"] })).json.order.id;
a = [await pay(o, "bob"), await release(o, "bob"), await call("GET", `/api/orders/${o}?buyer=bob`)];
check("bob on alice's order: 403 not-yours three times", a.every((x) => x.code === "not-yours"), tally(a));
check("and it is still held", sql(`SELECT status FROM orders WHERE id='${o}'`)[0][0] === "held");
done();
