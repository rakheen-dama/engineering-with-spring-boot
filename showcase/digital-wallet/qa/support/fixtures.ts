import { expect, test as base, type APIRequestContext, type Page } from "@playwright/test";
import { Api, by } from "./api";
import { BASE_URL, K3D } from "./env";
import { service } from "./infra";
import { actAs, BooksPage, type Who } from "./page";
import { Operator, Someone } from "./people";
import { APP } from "./stack";
import { NO_FAULTS, World } from "./world";

// What a journey works with. `journey` keeps its people and what it stopped; after the journey, passed or not, it puts
// everything back and checks the books, as ACCEPTANCE.md asks at the end of every journey.

export class Journey {
  readonly people: Someone[] = [];
  private readonly down = new Set<string>();

  constructor(private readonly request: APIRequestContext, private readonly world: World) {}

  /** Opens an account with a card and a bank linked, and this much in it. */
  async person(name: string, balance = 0): Promise<Someone> {
    const person = await Someone.open(this.request, name);
    this.people.push(person);
    await person.link("test-card");
    await person.link("test-bank");
    if (balance) await person.topUp(balance);
    return person;
  }

  async shop(name: string): Promise<Someone> {
    const shop = await Someone.open(this.request, name, "shop");
    this.people.push(shop);
    return shop;
  }

  /** Somebody who opened their account on the page. */
  async joined(handle: string): Promise<Someone> {
    const person = await Someone.find(this.request, handle);
    this.people.push(person);
    return person;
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
    return (await this.world.get("/api/system/health")).services[name] === "UP";
  }

  async putBack() {
    const services = [...this.down].sort((a, b) => Number(b === "kafka") - Number(a === "kafka"));
    services.forEach((name) => this.start(name));
    for (const name of services.filter((s) => s !== "kafka")) await by(Date.now() + 120_000, `${name} is back`, () => this.ready(name), 1000);
    await this.world.set(NO_FAULTS);
  }

  async nothingInProgress() {
    let left: string[] = [];
    await by(Date.now() + 180_000, "nothing of the journey is in progress", async () => {
      left = [...(await this.world.runsUnderWay()), ...(await Promise.all(this.people.map((p) => p.inProgress()))).flat()];
      return left.length === 0;
    }, 1000).catch((e) => {
      throw new Error(`${e.message}; still: ${left.join(", ")}`);
    });
  }

  /** The gateway's clock, to the second. */
  readonly serverNow = async (): Promise<number> => Date.parse((await new Api(this.request).call("GET", "/api/meta")).headers()["date"]);
}

/** Journeys that stop or kill a service. They are for compose: on k3d the app only has to show that it deploys and works. */
const BREAKS_SOMETHING = /^J[567] /;

interface Fixtures {
  composeOnly: void;
  api: APIRequestContext;
  operator: Operator;
  world: World;
  journey: Journey;
  /** A browser of its own, acting as somebody (or as nobody yet), with its own video. */
  openAs: (who: Who | null) => Promise<Page>;
}

export const test = base.extend<Fixtures>({
  composeOnly: [async ({}, use, info) => {
    info.skip(K3D && BREAKS_SOMETHING.test(info.title), "it stops or kills a service, which is tried on compose only (deploy/DEPLOYMENT.md)");
    await use();
  }, { auto: true }],
  api: async ({ playwright }, use) => {
    const request = await playwright.request.newContext({ baseURL: BASE_URL });
    await use(request);
    await request.dispose();
  },
  operator: async ({ api }, use) => use(new Operator(api)),
  world: async ({ api }, use) => use(new World(api)),
  openAs: async ({ browser }, use, info) => {
    const contexts: Awaited<ReturnType<typeof browser.newContext>>[] = [];
    await use(async (who) => {
      const size = { width: 1440, height: 900 };
      const name = who === null ? "page" : who === "operator" ? who : who.handle;
      const context = await browser.newContext({ baseURL: BASE_URL, viewport: size, recordVideo: { dir: info.outputPath(`video-${name}`), size } });
      contexts.push(context);
      const page = await context.newPage();
      await page.goto("/");
      if (who) await actAs(page, who);
      return page;
    });
    for (const context of contexts) {
      for (const [i, page] of context.pages().entries()) await page.screenshot({ path: info.outputPath(`at-the-end-${contexts.indexOf(context)}-${i}.png`), fullPage: true }).catch(() => {});
      await context.close();
    }
  },
  journey: async ({ api, world, openAs }, use) => {
    const journey = new Journey(api, world);
    await use(journey);
    await test.step("at the end: the books", async () => {
      await journey.putBack();
      await journey.nothingInProgress();
      const books = new BooksPage(await openAs("operator"));
      await books.open();
      const found = await books.checkNow(journey.serverNow);
      console.log(`  the books: ${JSON.stringify(found)}`);
      expect({ ...found, onHold: undefined }, "the books add up and agree with the network").toEqual({ outOfBalance: 0, differing: 0, total: 0, unexplained: 0, onHold: undefined });
      expect(found.onHold.ledger, "money on hold equals the open cash-outs").toBe(found.onHold.cashOuts);
    });
  },
});

export { expect };
