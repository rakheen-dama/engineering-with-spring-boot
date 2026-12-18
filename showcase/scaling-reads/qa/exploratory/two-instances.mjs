import { ask, container, newProduct, pause, play, queries, redis, report, sql, until } from "./lib.mjs";

// Two instances behind one address (PLAN.md section 6, "Two instances"). Start them with two-instances.sh up.

const FRONT = "http://localhost:31140";
const TROWEL = 1;
const books = async (product) => (await ask("GET", `/api/products/${product}/check`, undefined, FRONT)).json;
const both = (run) => Object.keys(run.instances).length === 2;
const pages = (run) => run.told.cache + run.told.waited + run.told.rebuilt;

await until("no copy of the trowel is left", async () =>
  (await ask("GET", `/api/products/${TROWEL}/copies`, undefined, FRONT)).json.copies.every((c) => c.holds === "nothing"), 70_000);
let before = queries();
const rush = await play({ scenario: "at-once", productId: TROWEL, visitors: 300 }, FRONT);
report([
  ["300 at once on an expired page: queries", queries() - before === 1, `+${queries() - before}, told ${JSON.stringify(rush.told)}`],
  ["all 300 got the page, from both instances", pages(rush) === 300 && both(rush), JSON.stringify(rush.instances)],
]);

const product = await newProduct("two", FRONT);
before = queries();
const stream = await play({ scenario: "stream", productId: product, readsPerSecond: 200, seconds: 20, reviewEverySeconds: 1 }, FRONT);
const after = await books(product);
report([
  ["J5's stream: pages older than a confirmed review", stream.olderThanConfirmed === 0, stream.olderThanConfirmed],
  ["4,000 pages, from both instances", pages(stream) === 4000 && both(stream), `${JSON.stringify(stream.told)} ${JSON.stringify(stream.instances)}`],
  ["20 reviews, the books agree", after.reviews === 20 && after.agrees, `${after.reviews}, ${after.differences}; ${queries() - before} queries`],
]);

const killed = await newProduct("two-killed", FRONT);
const running = play({ scenario: "stream", productId: killed, readsPerSecond: 200, seconds: 20, reviewEverySeconds: 1 }, FRONT);
await pause(8_000);
container("kill", "app-2");
let survived, left;
try {
  survived = await running;
  left = await books(killed);
} finally {
  container("start", "app-2");
}
report([
  ["app-2 killed in the stream: the other goes on", pages(survived) >= 3_900, `${JSON.stringify(survived.told)} ${JSON.stringify(survived.instances)} ${JSON.stringify(survived.errors)}`],
  ["pages older than a confirmed review", survived.olderThanConfirmed === 0, survived.olderThanConfirmed],
  ["confirmed reviews are all counted, the books agree", left.reviews >= survived.reviewsConfirmed && left.agrees, `${survived.reviewsConfirmed} confirmed, ${left.reviews} counted`],
]);
await until("app-2 is ready", async () => (await fetch("http://localhost:31152/actuator/health/readiness")).ok);

const orphan = await newProduct("two-orphan", FRONT);
container("pause", "postgres");
let turnLeft, answer;
try {
  try {
    const lost = ask("GET", `/api/products/${orphan}`).catch(() => null);      // straight to app-1
    await until("app-1 has the product's turn", () => redis("EXISTS", `product:${orphan}:rebuild`) === "1", 5_000);
    container("kill", "app");
    await lost;
  } finally {
    container("unpause", "postgres");
  }
  await until("Postgres answers", () => sql("SELECT 1") === "1");
  turnLeft = redis("PTTL", `product:${orphan}:rebuild`);
  answer = await ask("GET", `/api/products/${orphan}`, undefined, FRONT);
} finally {
  container("start", "app");
}
report([["a rebuild's holder killed: the other instance answers within 3 s", answer.status === 200 && answer.ms < 3_000,
  `${answer.status} from ${answer.json.served?.answeredBy} in ${answer.ms} ms, the dead one's turn had ${turnLeft} ms left`]]);
