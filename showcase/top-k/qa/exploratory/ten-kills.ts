// Ten kills in a row, while 500 loans a second come in: each time a service is started at once and killed again a few seconds later, sometimes before
// it is ready. Not a journey.
//   node exploratory/ten-kills.ts [loan-counter,loan-ingest,kafka] [times=10]
import { titlesOnEveryShard } from "../support/loans.ts";
import { kill, start } from "../support/infra.ts";
import { named } from "../support/wait.ts";
import { main } from "./lib.ts";

const services = (process.argv[2] ?? "loan-counter,loan-ingest,kafka").split(",");
const times = Number(process.argv[3] ?? 10);

await main(async ({ rush, truth, exact }) => {
  for (const [i, service] of services.entries()) {
    const sending = rush(titlesOnEveryShard(`ten${i}`, 8), 500, 600);
    const pauses: string[] = [];
    await named(sending.began + 3000);
    let at = 0;
    for (let n = 0; n < times; n++) {
      await kill(service);
      at = Date.now();
      await start(service);
      // Kafka needs 14 to 16 s before it says anything: every other time it gets them.
      const pause = service === "kafka" ? (n % 2 ? 5000 : 20_000) : 1000 + Math.random() * 11_000;
      pauses.push((pause / 1000).toFixed(0));
      if (n < times - 1) await named(at + pause);
    }
    const receipts = await sending.enough();
    truth.add(sending.loans);
    await exact(`${service} killed ${times} times, ${pauses.join(", ")} s apart`, receipts, 90, Math.max(at, ...receipts.map((r) => r.tries.at(-1)!.got)));
    console.log(`      ${sending.loans.length} loans; answers other than 202: ${JSON.stringify(sending.failures())}`);
  }
}, { services });
