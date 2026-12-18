// Exploratory (QA 2026-12-18, k3d): races whose buyers certainly land on different pods. Each pod is reached through a
// port-forward of its own, request i goes to pod i mod 2, and the rows are checked by SQL.
// QA_ENV=k3d BASE_URL=http://contention.localhost:38080 node exploratory/k3d-two-pods.mjs
import { spawn } from "node:child_process";
import { books, check, done, event, kube, kubectl, sql, tally } from "./lib.mjs";
const pods = kubectl("get", "pods", "-l", "app.kubernetes.io/name=app", "--field-selector=status.phase=Running", "-o", "jsonpath={.items[*].metadata.name}").split(" ").slice(0, 2);
check("two app pods", pods.length === 2, pods);
const forwards = await Promise.all(pods.map((pod) => new Promise((ok, no) => {
  const p = spawn("kubectl", [...kube, "port-forward", `pod/${pod}`, ":8080"]);
  p.stdout.on("data", (d) => { const m = /127.0.0.1:(\d+)/.exec(d); if (m) ok({ p, url: `http://127.0.0.1:${m[1]}` }); });
  p.on("exit", () => no(new Error(`port-forward to ${pod} ended`)));
})));
const served = [0, 0];
const post = async (i, path, body) => {
  const r = await fetch(forwards[i % 2].url + path, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body) });
  const json = await r.json(); served[i % 2]++;
  return { status: r.status, code: json.code, json };
};
const all = (n, f) => Promise.all(Array.from({ length: n }, (_, i) => f(i)));
const perPod = (a) => a.reduce((n, x, i) => { if (x.status === 201) n[i % 2]++; return n; }, [0, 0]);
const T = Date.now().toString(36);
try {
  for (let round = 1; round <= 10; round++) {
    const e = await event(`two pods seat ${round}`, 1, 5);
    const a = await all(40, (i) => post(i, `/api/events/${e}/holds`, { buyer: `s${round}-${T}-${i}`, seats: ["A5"] }));
    check(`one seat, 40 buyers, round ${round}: 1 held, 39 taken`, tally(a)["201"] === 1 && tally(a)["409 seat-taken"] === 39, { ...tally(a), winner: pods[a.findIndex((x) => x.status === 201) % 2] });
  }
  let e = await event("two pods limit", 5, 10, 50);
  let a = await all(30, (i) => post(i, `/api/events/${e}/holds`, { buyer: "carol", ...(i % 3 ? { seats: [`${"ABCDE"[i % 5]}${Math.floor(i / 5) + 1}`] } : { standing: 1 }) }));
  check("carol in 30 tabs over two pods: 4 held, 26 limit-reached", tally(a)["201"] === 4 && tally(a)["422 limit-reached"] === 26, { ...tally(a), heldPerPod: perPod(a) });
  check("carol has 4", (await books(e, "limit")).mostPerBuyer === 4);

  e = await event("two pods standing", 0, 0, 25);
  a = await all(80, (i) => post(i, `/api/events/${e}/holds`, { buyer: `w${T}-${i}`, standing: 1 }));
  check("80 buyers for 25 standing: 25 held, 55 sold out", tally(a)["201"] === 25 && tally(a)["409 sold-out"] === 55, { ...tally(a), heldPerPod: perPod(a) });
  // every order is paid on the other pod, twice, at once with a pay on its own
  const paid = await Promise.all(a.flatMap((x, i) => (x.status === 201 ? [i + 1, i + 1, i].map((pod) => post(pod, `/api/orders/${x.json.order.id}/pay`, { buyer: `w${T}-${i}` })) : [])));
  check("each paid three times over both pods: all 200", paid.every((x) => x.status === 200), tally(paid));
  const b = await books(e, "standing");
  check("25 tickets, nothing on hand", b.standingTickets === 25 && b.onHand === 0);
  check("both pods served", Math.min(...served) > 100, Object.fromEntries(pods.map((p, i) => [p, served[i]])));
  check("no seat of any event has two tickets", sql("SELECT count(*) FROM (SELECT seat_id FROM tickets WHERE seat_id IS NOT NULL GROUP BY 1 HAVING count(*)>1) x")[0][0] === "0");
} finally {
  for (const f of forwards) { f.p.removeAllListeners("exit"); f.p.kill(); }
}
done();
