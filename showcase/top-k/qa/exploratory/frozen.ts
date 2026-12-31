// A part is frozen (docker pause) instead of killed, while 500 loans a second come in: it keeps its connections and says nothing. Not a journey.
//   node exploratory/frozen.ts [postgres,kafka,redis,loan-counter] [seconds=30]
// A frozen loan-counter is the interesting one: Kafka gives its partitions away after 10 s, and it wakes up with sums in its hands that must not count.
import { titlesOnEveryShard } from "../support/loans.ts";
import { freeze, thaw } from "../support/infra.ts";
import { named } from "../support/wait.ts";
import { check, main, seconds } from "./lib.ts";

const services = (process.argv[2] ?? "postgres,kafka,redis,loan-counter").split(",");
const away = Number(process.argv[3] ?? 30);
const frozen = new Set<string>();

await main(async ({ rush, watch, truth, exact, desk }) => {
  for (const [i, service] of services.entries()) {
    const sending = rush(titlesOnEveryShard(`ice${i}`, 8), 500, away + 15);
    await named(sending.began + 5000);
    const from = Date.now();
    frozen.add(service);
    await freeze(service);
    if (service === "redis") {
      const blank = await watch.until(from + 15_000, "", () => false, { from: from + 1500 }).catch(() => watch.since(from + 1500));
      const other = Array.isArray(blank) ? blank.filter((s) => s.code !== "figures-unavailable") : [blank];
      check(!other.length, "redis frozen: every question gets 503 figures-unavailable", [...new Set(other.map((s) => `${s.status} ${s.code}`))].join(", "));
      check(watch.since(from).every((s) => s.got - s.sent < 4000), "redis frozen: and soon");
    } else {
      const stopped = await watch.until(from + 15_000, "stopped", (s) => s.state === "stopped", { from }).catch(() => null);
      check(!!stopped, `${service} frozen: the board says \`stopped\` within 15 s`, stopped ? seconds(from, stopped.got) : "");
      const none = watch.since(from).filter((s) => s.status !== 200);
      check(!none.length, `${service} frozen: the board answers all the time`, [...new Set(none.map((s) => `${s.status} ${s.code}`))].join(", "));
    }
    if (service === "kafka") {
      const refused = await desk.try([{ titleId: sending.receipts[0].loans[0].titleId, at: Date.now() - 8 * 24 * 3600_000 }]);
      check(refused.status === 422, "kafka frozen: what is refused anyway is refused at once", refused.status);
      const slow = sending.receipts.flatMap((r) => r.tries).filter((t) => t.sent > from + 1000 && (t.status !== 503 || t.got - t.sent > 5000));
      check(!slow.length, "kafka frozen: handing in gets 503 within 5 s", [...new Set(slow.map((t) => `${t.status} ${t.code} after ${seconds(t.sent, t.got)}`))].slice(0, 5).join(", "));
    }
    await named(from + away * 1000);
    const at = Date.now();
    await thaw(service);
    frozen.delete(service);
    const receipts = await sending.done;
    truth.add(sending.loans);
    await exact(`${service} frozen for ${away} s`, receipts, 90, Math.max(at, ...receipts.map((r) => r.tries.at(-1)!.got)));
    console.log(`      answers other than 202: ${JSON.stringify(sending.failures())}`);
  }
}, { putBack: async () => { for (const s of frozen) await thaw(s); } });
