// Independent QA: phones that send slowly, read slowly or never finish, while Ada and Dee go on. Not a journey.   node exploratory/qa-slow.ts [connections=600]
import { connect, type Socket } from "node:net";
import { area, away } from "../support/geo.ts";
import { requests, settled } from "../support/road.ts";
import { Person } from "../support/api.ts";
import { check, main, since } from "./lib.ts";

const many = Number(process.argv[2] ?? 600);
const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms));
const here = area("J2");

await main("J2", async (scene) => {
  const { ada } = scene;
  await scene.phone("dee", away(here, 300), "ACCEPT");
  const kinds: Record<string, (s: Socket, n: number) => void> = {
    "a header a second": (s) => { s.write("GET /api/meta HTTP/1.1\r\nHost: localhost:31100\r\n"); const t = setInterval(() => s.write("X-A: 1\r\n"), 1000); s.on("close", () => clearInterval(t)); },
    "a body of a byte a second": (s) => { s.write("POST /api/fares HTTP/1.1\r\nHost: localhost:31100\r\nX-Acting-As: cas\r\nContent-Type: application/json\r\nContent-Length: 500\r\n\r\n{"); const t = setInterval(() => s.write(" "), 1000); s.on("close", () => clearInterval(t)); },
    "asks and never reads": (s, n) => { s.pause(); for (let i = 0; i < 20; i++) s.write(`GET /api/docs/ride-service?${n} HTTP/1.1\r\nHost: localhost:31100\r\n\r\n`); },
  };
  for (const [kind, act] of Object.entries(kinds)) {
    const open = new Set<Socket>();
    let refused = 0;
    for (let n = 0; n < many; n++) {
      const s = connect(31100, "127.0.0.1", () => act(s, n));
      s.on("error", () => refused++).on("close", () => open.delete(s));
      open.add(s);
    }
    const began = Date.now();
    await sleep(3000);
    const looks: number[] = [];
    const bad: string[] = [];
    while (Date.now() - began < 20_000) {
      const at = Date.now();
      const a = await ada.call("GET", "/api/rides/current").catch((e) => ({ status: 0, body: { code: e.message } }));
      if (a.status === 200) looks.push(Date.now() - at);
      else bad.push(`${a.status} ${a.body?.code}`);
      await sleep(500);
    }
    const left = open.size;
    check(!bad.length, `${many} phones, ${kind}: Ada's looks are answered`, `${looks.length} answered, longest ${Math.max(...looks)} ms; refused ${bad.length ? `${bad.length}: ${[...new Set(bad)].join(", ")}` : 0}; ${left} of the ${many} still connected after 20 s, ${refused} broken off`);
    const ride = await requests(ada, here).catch((e) => (check(false, "Ada can request meanwhile", e.message), null));
    if (ride) {
      const how = await settled(ada, ride.id, ride.at + 65_000);
      check(how.status === "MATCHED", "and is matched meanwhile", `${how.status} after ${since(ride.at)}`);
      for (const step of ["pickup", "complete"]) await new Person("dee").call("POST", `/api/rides/${ride.id}/${step}`);
    }
    for (const s of open) s.destroy();
    await sleep(3000);
  }
});
