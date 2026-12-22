// Independent QA: a friendship withdrawn while a part is away. Does the withdrawn friend stop seeing, and the friend who is back see again,
// once it returns? Twice for each part. Not a journey.  node exploratory/qa-friends.ts
import { Athlete, madeUp } from "../support/api.ts";
import { kill, start } from "../support/stack.ts";
import { named, within } from "../support/wait.ts";
import { check, logged, main, since } from "./lib.ts";

const victims = (process.argv[2] ?? "live-service,redis,kafka,live-service+kafka,redis+kafka").split(",").map((v) => v.replace("+", ","));

await main(async () => {
  const began = Date.now();
  const [ada, ben] = [new Athlete("ada"), new Athlete("ben")];
  for (let round = 1; round <= 2; round++) {
    for (const victim of victims) {
      const parts = victim.split(",");
      const ride = madeUp({ count: 200, end: Date.now() + 300_000 });
      let n = 1;
      let sharing = true;
      const sharer = (async () => {
        for (; sharing && n < 200; n++) {
          const next = Date.now() + 2000;
          await ada.share(ride, n, Math.max(0, n - 50)).catch(() => {});
          await named(next);
        }
      })();
      try {
        await within(15, "ben follows ada", async () => (await ben.follow("ada")).status === 200, 500);
        for (const p of parts) await kill(p);
        const cut = Date.now();
        await ada.unfriend("ben");
        await named(cut + 8000);
        for (const p of parts) await start(p);
        const back = Date.now();
        let seen = 0;
        const meanwhile: Record<string, number> = {};
        let firstSeen = "";
        const stopped = await within(90, "", async () => {
          const a = await ben.follow("ada");
          const k = `${a.status} ${a.body?.code ?? ""}`.trim();
          meanwhile[k] = (meanwhile[k] ?? 0) + 1;
          if (a.status === 200 && !firstSeen) firstSeen = since(back);
          return a.status === 404;
        }, 500).then(() => since(back), () => "never in 90 s");
        console.log(`  round ${round}, ${victim}: Ben's polls after the start until 404: ${JSON.stringify(meanwhile)}${firstSeen ? `, the first 200 ${firstSeen} after it` : ""}`);
        for (let i = 0; i < 10; i++) {
          if ((await ben.follow("ada")).status === 200) seen++;
          await named(Date.now() + 500);
        }
        check(!stopped.startsWith("never") && seen === 0, `round ${round}, ${victim} away while Ada withdrew: Ben no longer follows`, `404 ${stopped} after the start, then ${seen} of 10 polls 200`);
        await ada.befriend("ben");
        const again = Date.now();
        const follows = await within(90, "", async () => (await ben.follow("ada")).status === 200, 500).then(() => since(again), () => "never in 90 s");
        check(!follows.startsWith("never"), `round ${round}, ${victim}: once friends again Ben follows`, follows);
      } finally {
        sharing = false;
        await sharer;
        await ada.befriend("ben").catch(() => {});
        await ada.share(ride, n, n - 1, "FINISHED").catch(() => {});
      }
      await within(120, "everything ready", async () => (await ada.call("GET", "/api/system/health")).body?.status === "UP", 1000);
    }
  }
  await logged(began);
}, ["live-service", "redis", "kafka"]);
