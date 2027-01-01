import { expect, type Page } from "@playwright/test";
import { Api, eventually } from "./api";
import { containers as outside, probe, sql } from "./stack";

// Thistlewick's own QA helpers: products, the UI's moves, and the books. What only the outside can see and do (stack.ts) is
// passed on from here.

export { metric, monitor, probe, queries, redis, sql } from "./stack";
export const containers = {
  ...outside,
  healthy: (service: string) => eventually(async () => outside.isHealthy(service), 60_000, `${service} is healthy`),
};

export const TROWEL = 1;

export const notes = () => Number(sql("SELECT count(*) FROM pending_refreshes"));

export interface Copy {
  copy: number;
  holds: "page" | "mark" | "nothing";
  version: number;
  secondsLeft: number;
}
export const copies = async (api: Api, product: number) => (await api.get<{ redisAway: boolean; copies: Copy[] }>(`/api/products/${product}/copies`)).copies;

export interface Read {
  product: { version: number; price: number; reviews: number; newest: { shopper: string; comment: string }[] };
  served: { from: "cache" | "waited" | "rebuilt"; copy: number; queries: number; redisAway: boolean };
  facts: { key: string; text: string }[];
}
export const read = (api: Api, product: number) => api.get<Read>(`/api/products/${product}`);

/** A product of this journey's own. */
export async function newProduct(api: Api, name: string, price = 10): Promise<number> {
  const unique = `${name}-${Date.now().toString(36)}`;
  const added = await api.post<{ product: { id: number } }>("/api/products", {
    sku: unique.replace(/[^A-Za-z0-9]+/g, "-"), name: unique, description: "Made by a QA journey.", price, category: "hand-tools",
  });
  return added.product.id;
}

/** The books: the summary, the counted reviews and every cached copy agree, and nothing is left to do. */
export async function booksAgree(api: Api, product: number) {
  const check = await api.get<{ agrees: boolean; differences: string[]; reviews: number; version: number; pendingRefresh: number | null }>(`/api/products/${product}/check`);
  expect(check.differences).toEqual([]);
  expect(check.agrees).toBe(true);
  expect(check.pendingRefresh).toBeNull();
  return check;
}

export async function become(page: Page, shopper: string) {
  await page.getByTestId("shopper").fill(shopper);
  await page.getByTestId("shopper").press("Enter");
  await expect(page.getByTestId("shopper")).toHaveAttribute("data-shopper", shopper);
}

export async function openProduct(page: Page, product: number, shopper: string) {
  await page.goto(`/#/product?id=${product}`);
  await become(page, shopper);
  await expect(page.getByTestId("product-title")).toBeVisible();
}

export async function sendReview(page: Page, stars: number, comment: string) {
  await page.getByTestId(`stars-${stars}`).check({ force: true });
  await page.getByTestId("comment").fill(comment);
  const answer = page.waitForResponse((r) => r.request().method() === "PUT" && r.url().includes("/reviews/"));
  await page.getByTestId("send-review").click();
  return answer;
}

export interface Stream {
  readsPerSecond: number;
  seconds: number;
  share?: number;
  reviewEverySeconds?: number;
}
export interface Tally {
  answered: number;
  told: Record<"cache" | "waited" | "rebuilt" | "busy" | "error", number>;
  copies: Record<string, number>;
  versions: Record<string, number>;
  instances: Record<string, number>;
  reviewsConfirmed: number;
  olderThanConfirmed: number;
  errors: Record<string, number>;
  done: boolean;
}

/** Lets visitors in from the Visitors screen. Returns the run's id as soon as it has begun. */
export async function letIn(page: Page, product: number, what: { visitors: number } | Stream): Promise<string> {
  await page.goto(`/#/visitors?product=${product}`);
  await expect(page.getByTestId("visitors-product")).toHaveValue(String(product));
  if ("visitors" in what) {
    await page.getByTestId("visitors-scenario").selectOption("at-once");
    await page.getByTestId("visitors-visitors").fill(String(what.visitors));
  } else {
    await page.getByTestId("visitors-scenario").selectOption("stream");
    await page.getByTestId("visitors-readsPerSecond").fill(String(what.readsPerSecond));
    await page.getByTestId("visitors-seconds").fill(String(what.seconds));
    await page.getByTestId("visitors-share").fill(String(what.share ?? 100));
    await page.getByTestId("visitors-reviewEverySeconds").fill(String(what.reviewEverySeconds ?? 0));
  }
  const started = page.waitForResponse((r) => r.request().method() === "POST" && r.url().endsWith("/api/demo-visitors/runs"));
  await page.getByTestId("visitors-run").click();
  const response = await started;
  expect(response.status(), await response.text()).toBe(201);
  return (await response.json()).id;
}

/** Waits until the screen says it is over, then returns the whole tally (the screen's numbers come from it). */
export async function tally(page: Page, api: Api, run: string, seconds = 30): Promise<Tally> {
  await expect(page.getByTestId("visitors-status")).toHaveText("done", { timeout: seconds * 1000 });
  const t = await api.get<Tally>(`/api/demo-visitors/runs/${run}`);
  for (const key of ["cache", "waited", "rebuilt", "busy", "error"] as const) {
    await expect(page.getByTestId(`told-${key}`)).toHaveText(String(t.told[key]));
  }
  await expect(page.getByTestId("older")).toHaveText(String(t.olderThanConfirmed));
  console.log(`  ${t.answered} answered: ${JSON.stringify(t.told)}, copies ${JSON.stringify(t.copies)}, reviews ${t.reviewsConfirmed}, older ${t.olderThanConfirmed}${Object.keys(t.errors).length ? `, ${JSON.stringify(t.errors)}` : ""}`);
  return t;
}

export const ready = async () => (await probe("readiness")) === "UP";
