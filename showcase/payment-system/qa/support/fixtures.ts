import { expect, test as base, type Page } from "@playwright/test";
import { by } from "./api";
import { Dashboard, signInAs } from "./dashboard";
import { BASE_URL, type User } from "./env";
import { service } from "./infra";
import { Merchant } from "./merchant";
import { Shop } from "./shop";
import { APP } from "./stack";

// What a journey works with. `journey` keeps its payments and what it stopped; after the journey, passed or not, it puts
// the outside world back and makes ACCEPTANCE.md's check: every ledger total is 0, no payment has two approvals.

export class Journey {
  readonly payments = new Set<string>();
  private readonly down = new Set<string>();

  constructor(private readonly operator: Dashboard) {}

  payment(id: string): string {
    this.payments.add(id);
    return id;
  }

  stop(name: string) {
    this.down.add(name);
    service(APP, name).stop();
  }

  kill(name: string) {
    this.down.add(name);
    service(APP, name).kill();
  }

  start(name: string) {
    service(APP, name).start();
    this.down.delete(name);
  }

  /** By its readiness probe, as the gateway reports it. */
  async ready(name: string): Promise<boolean> {
    return (await this.operator.get("/api/system/health")).services[name] === "UP";
  }

  async putBack() {
    const services = [...this.down];
    services.forEach((name) => this.start(name));
    for (const name of services.filter((s) => s !== "connect")) await by(Date.now() + 120_000, `${name} is back`, () => this.ready(name), 1000);
    await this.operator.call("DELETE", "/api/demo/network/faults");
    await this.operator.call("PUT", "/api/demo/shop/webhook-mode", { mode: "normal" });
  }

  async checkBooks() {
    const ledger = await this.operator.get("/api/operator/ledger");
    expect(ledger.totals.filter((t: any) => t.amount !== 0), "every currency's ledger total is 0").toEqual([]);
    const sums: Record<string, number> = {};
    for (const a of ledger.accounts) sums[a.currency] = (sums[a.currency] ?? 0) + a.amount;
    expect(Object.entries(sums).filter(([, sum]) => sum !== 0), "and so is the sum of its accounts").toEqual([]);
    for (const payment of this.payments) expect(await this.operator.approvals(payment), `approvals of ${payment}`).toBeLessThanOrEqual(1);
  }
}

interface Fixtures {
  demo: Dashboard;
  other: Dashboard;
  operator: Dashboard;
  merchant: Merchant;
  journey: Journey;
  shop: Shop;
  /** A browser of its own, signed in through the form. The shop has the test's own page. */
  openAs: (user: User) => Promise<Page>;
}

const signedIn = (user: User) => async ({ playwright }: { playwright: typeof import("playwright-core") }, use: (d: Dashboard) => Promise<void>) => {
  const request = await playwright.request.newContext({ baseURL: BASE_URL });
  const dashboard = new Dashboard(request, user);
  await dashboard.signIn();
  await use(dashboard);
  await request.dispose();
};

export const test = base.extend<Fixtures>({
  demo: signedIn("demo"),
  other: signedIn("other"),
  operator: signedIn("operator"),
  merchant: async ({}, use) => use(new Merchant()),
  journey: async ({ operator }, use) => {
    const journey = new Journey(operator);
    await use(journey);
    await test.step("at the end: the books", async () => {
      await journey.putBack();
      await journey.checkBooks();
    });
  },
  shop: async ({ page, journey }, use) => use(new Shop(page, (payment) => journey.payment(payment))),
  openAs: async ({ browser }, use, info) => {
    const contexts: Awaited<ReturnType<typeof browser.newContext>>[] = [];
    await use(async (user) => {
      const size = { width: 1440, height: 900 };
      const context = await browser.newContext({ baseURL: BASE_URL, viewport: size, recordVideo: { dir: info.outputPath(`video-${user}`), size } });
      contexts.push(context);
      const page = await context.newPage();
      await page.goto("/");
      await signInAs(page, user);
      return page;
    });
    for (const context of contexts) await context.close();
  },
});

export { expect };
