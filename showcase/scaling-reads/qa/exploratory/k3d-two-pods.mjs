import { addresses, appPods, killPod, kube, podsNow, podsOf } from "./k3d.mjs";
import { ask, cacheInUse, container, newProduct, pause, play, queries, redis, report, until } from "./lib.mjs";
import { race } from "./race.mjs";

// k3d only: two pods of the app, as production runs them (two-instances.mjs and two-staleness.mjs are compose's). Afterwards one again.
//   QA_ENV=k3d node exploratory/k3d-two-pods.mjs [together | races | killed | cache …]

const TROWEL = 1;
const books = async (product) => (await ask("GET", `/api/products/${product}/check`)).json;
const both = (run) => Object.keys(run.instances).length === 2;
const pages = (run) => run.told.cache + run.told.waited + run.told.rebuilt;
const stream = (productId) => play({ scenario: "stream", productId, readsPerSecond: 200, seconds: 20, reviewEverySeconds: 1 });
const bothReady = () => until("both pods are ready", () => podsOf("app").filter((p) => p.status.containerStatuses?.[0]?.ready).length === 2, 90_000);

const parts = {
  async together() {
    await until("no copy of the trowel is left", async () =>
      (await ask("GET", `/api/products/${TROWEL}/copies`)).json.copies.every((c) => c.holds === "nothing"), 70_000);
    let before = queries();
    const rush = await play({ scenario: "at-once", productId: TROWEL, visitors: 300 });
    report([
      ["300 at once on an expired page: queries", queries() - before === 1, `+${queries() - before}, told ${JSON.stringify(rush.told)}`],
      ["all 300 got the page, from both pods", pages(rush) === 300 && both(rush), JSON.stringify(rush.instances)],
    ]);
    const product = await newProduct("two");
    before = queries();
    const run = await stream(product), after = await books(product);
    report([
      ["J5's stream: pages older than a confirmed review", run.olderThanConfirmed === 0, run.olderThanConfirmed],
      ["4,000 pages, from both pods", pages(run) === 4_000 && both(run), `${JSON.stringify(run.told)} ${JSON.stringify(run.instances)}`],
      ["20 reviews, the books agree", after.reviews === 20 && after.agrees, `${after.reviews}, ${after.differences}; ${queries() - before} queries`],
    ]);
  },
  /** Changes at one pod, reads at the other: each through an address of its own. */
  async races(pods) {
    const [a, b] = await addresses(pods);
    await race({ label: "writes at one pod, reads at the other", writeTo: [a], readFrom: [b], seconds: 15 });
    await race({ label: "the other way round", writeTo: [b], readFrom: [a], seconds: 15 });
    await race({ label: "both at both, 20 products", products: 20, writers: 2, readers: 3, writePause: 20, writeTo: [a, b], readFrom: [b, a], seconds: 15 });
  },
  async killed(pods) {
    const killed = await newProduct("two-killed"), running = stream(killed);
    await pause(8_000);
    killPod(pods[1]);
    const survived = await running, left = await books(killed);
    report([
      ["one pod killed in the stream: the other goes on", pages(survived) >= 3_900, `${JSON.stringify(survived.told)} ${JSON.stringify(survived.instances)} ${JSON.stringify(survived.errors)}`],
      ["pages older than a confirmed review", survived.olderThanConfirmed === 0, survived.olderThanConfirmed],
      ["confirmed reviews are all counted, the books agree", left.reviews >= survived.reviewsConfirmed && left.agrees, `${survived.reviewsConfirmed} confirmed, ${left.reviews} counted`],
    ]);
    await bothReady();

    const orphan = await newProduct("two-orphan"), [first, second] = await addresses(pods);
    container("pause", "postgres");
    let turnLeft;
    try {
      const lost = ask("GET", `/api/products/${orphan}`, undefined, first).catch(() => null);
      await until("the first pod has the product's turn", () => redis("EXISTS", `product:${orphan}:rebuild`) === "1", 5_000);
      killPod(pods[0]);
      await lost;
    } finally {
      container("unpause", "postgres");
    }
    turnLeft = redis("PTTL", `product:${orphan}:rebuild`);
    const answer = await ask("GET", `/api/products/${orphan}`, undefined, second);
    report([["a rebuild's holder killed: the other pod answers within 3 s", answer.status === 200 && answer.ms < 3_000,
      `${answer.status} from ${answer.json.served?.answeredBy} in ${answer.ms} ms, the dead one's turn had ${turnLeft} ms left`]]);
    await bothReady();
  },
  /** PLAN.md, risk 2: a pod that is deleted by hand has a successor before it is gone. Are there ever two caches, one with an old page in it? */
  async cache(pods) {
    const [a, b] = await addresses(pods);
    await cacheInUse();
    await race({ label: "the cache's pod deleted 10 times", products: 6, writers: 2, readers: 4, writePause: 60, readPause: 10, writeTo: [a, b], readFrom: [b, a], during: async () => {
      for (let i = 0; i < 10; i++) {
        await pause(500 + Math.random() * 1_500);
        await kube("delete", "pod", "-l", "app.kubernetes.io/name=valkey", "--wait=false");
        await until("a new cache", async () => (await podsNow("valkey")).some((p) => !p.metadata.deletionTimestamp && p.status.containerStatuses?.[0]?.ready));
        await cacheInUse();
      }
      await pause(3_000);
    } });
  },
};
const asked = process.argv.slice(2);
try {
  const pods = appPods(2);
  report([["two pods of the app", pods.length === 2, pods.map((p) => p.metadata.name).join(", ")]]);
  for (const part of asked.length ? asked : Object.keys(parts)) { await cacheInUse(); console.log(`== ${part} ${new Date().toISOString()}`); await parts[part](pods); }
} finally {
  appPods(1);
}
process.exit();
