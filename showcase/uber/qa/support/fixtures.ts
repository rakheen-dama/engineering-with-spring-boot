import { expect, test as base, type Browser, type BrowserContext } from "@playwright/test";
import { Dispatcher, everyServiceIsReady, heard, UNDER_WAY } from "./api.ts";
import { neverTwo } from "./books.ts";
import { BASE_URL, K3D } from "./env.ts";
import { area, type Area, type AreaName } from "./geo.ts";
import { cameBack, container, containers, databaseNow, isRunning, kill, look, offersSince, ridesSince, start, unwell, type Container } from "./infra.ts";
import { DispatcherAtWork, Driver, ridePage, Rider, Somebody } from "./people.ts";
import { cityGoesHome, DRIVERS, nobodyRides, partnersAnswer, RIDERS } from "./road.ts";
import type { Who } from "./screen.ts";
import { within } from "./wait.ts";

// What a journey works with: ACCEPTANCE.md's shared setup before it, and whatever it did, passed or not, everything running and nobody on the
// road after it. Then the books of the whole journey: nobody ever had two at once.

export class Journey {
  readonly area: Area;
  readonly gwen = new Dispatcher();
  /** The database's clock when the journey began. */
  since = 0;
  private readonly people: Somebody[] = [];
  private readonly down = new Set<string>();
  private readonly browser: Browser;
  /** How every container stood when the journey began, or when the journey itself started it again. */
  private stood: Container[] = [];
  private readonly crashed: string[] = [];

  constructor(browser: Browser, where: AreaName) {
    [this.browser, this.area] = [browser, area(where)];
  }

  // ── People ──

  private async context(who: Who, wide = false): Promise<BrowserContext> {
    const size = wide ? { width: 1440, height: 900 } : { width: 412, height: 915 };
    const context = await this.browser.newContext({ baseURL: BASE_URL, viewport: size, locale: "en-GB", timezoneId: "Europe/London", recordVideo: { dir: base.info().outputPath(`video-${this.people.length + 1}-${who}`), size } });
    context.setDefaultTimeout(15_000); // without it a click that can't work waits for the journey's end
    return context;
  }
  private async arrives<T extends Somebody>(somebody: T, address: string): Promise<T> {
    this.people.push(somebody);
    await somebody.app.open(address);
    await somebody.app.actAs(somebody.who);
    return somebody;
  }
  async rider(who: (typeof RIDERS)[number]) {
    const context = await this.context(who);
    return this.arrives(new Rider(context, await context.newPage(), who, this.area), ridePage(this.area));
  }
  async driver(who: (typeof DRIVERS)[number]) {
    const context = await this.context(who);
    return this.arrives(new Driver(context, await context.newPage(), who, this.area).listen(), "/drive");
  }
  async dispatcher() {
    const context = await this.context("gwen", true);
    return this.arrives(new DispatcherAtWork(context, await context.newPage(), "gwen", this.area), `/dispatch?at=${this.area.lat},${this.area.lng}`);
  }

  // ── The shared setup ──

  async begin() {
    let wrong: string[] = [];
    await within(30, "every container runs and is healthy", async () => (wrong = unwell((this.stood = await containers()))).length === 0 && everyServiceIsReady(), 1000).catch((e) => {
      throw new Error(`setup: ${e.message}: ${wrong.join("; ")}`);
    });
    await partnersAnswer();
    await cityGoesHome();
    await nobodyRides();
    // Whoever closed their page here a moment ago is still found for up to 30 s.
    await within(45, "setup: nobody is on duty in this area yet", async () => (await this.gwen.free(this.area)).drivers.length === 0, 1000);
    this.since = await databaseNow();
  }

  // ── Breaking things from outside ──

  async kill(service: string): Promise<number> {
    // Until now nobody but itself can have ended it; from here on its start is ours.
    const mine = this.stood.filter((c) => c.name === container(service));
    this.crashed.push(...cameBack(mine, await look([container(service)])));
    this.down.add(service);
    const at = Date.now();
    await kill(service);
    expect(await isRunning(service), `setup: ${service} is down`).toBe(false);
    return at;
  }
  /** Returns the moment before it was started. */
  async start(service: string): Promise<number> {
    const at = Date.now();
    await start(service);
    this.down.delete(service);
    const [now] = await look([container(service)]);
    this.stood = this.stood.map((c) => (c.name === now.name ? now : c));
    return at;
  }
  /** The journey made the containers anew itself (`down` and `up`). */
  async lookAgain() {
    this.stood = await containers();
  }

  // ── What the database says about this journey ──

  offers = async (ride?: string) => (await offersSince(this.since)).filter((o) => !ride || o.ride === ride);
  rides = async (rider?: string) => (await ridesSince(this.since)).filter((r) => !rider || r.rider === rider);
  async ride(id: string) {
    const found = (await this.rides()).find((r) => r.id === id);
    if (!found) throw new Error(`rides has no ${id}`);
    return found;
  }

  /** Known to the server: until then its page mustn't be left, or the browser drops the request. */
  isCancelled = (id: string) => within(10, "the ride is cancelled", async () => (await this.ride(id)).status === "CANCELLED");

  // ── At the end ──

  /** Whatever the journey did or failed at. One failure doesn't keep the rest from being done. */
  async putBack() {
    const wrong: string[] = [];
    const attempt = (what: () => Promise<unknown>) => what().then(() => true, (e) => (wrong.push((e as Error).message), false));

    for (const service of [...this.down]) await attempt(() => this.start(service));
    let unwellNow: string[] = [];
    const whole = await attempt(() => within(120, "everything is there again, and every service ready", async () => (unwellNow = unwell(await containers())).length === 0 && everyServiceIsReady(), 1000).catch((e) => {
      throw new Error(`${e.message}: ${unwellNow.join("; ")}`);
    }));
    for (const one of this.people) {
      await one.page.screenshot({ path: base.info().outputPath(`at-the-end-${one.who}.png`) }).catch(() => {});
      await one.context.close().catch(() => {});
    }
    await attempt(() => partnersAnswer());
    await attempt(() => cityGoesHome());
    await attempt(nobodyRides);
    if (whole && this.since) await attempt(async () => {
      const two = neverTwo(await this.offers(), await this.rides());
      if (two.length) throw new Error(`nobody ever has two at once: ${two.slice(0, 10).join("; ")}`);
      const open = (await this.rides()).filter((r) => UNDER_WAY.some((s) => s === r.status));
      if (open.length) throw new Error(`rides still under way: ${open.map((r) => `${r.id} ${r.rider}`).join(", ")}`);
    });
    // Last, so that it has seen all of it.
    await attempt(async () => {
      const back = [...this.crashed, ...cameBack(this.stood, await containers())];
      if (back.length) throw new Error(`no container ends by itself: ${back.join("; ")}`);
    });
    if (wrong.length) throw new Error(wrong.join("\n"));
  }
}

/** Journeys for compose only: on k3d Kerbline has to show that it deploys and works, not what it survives. */
const COMPOSE_ONLY: Partial<Record<AreaName, string>> = {
  J5: "it kills matching-service",
  J6: "it kills all three caches",
  J8: "it is a crowd of 250 people",
};

export const test = base.extend<{ where: AreaName; journey: Journey }>({
  where: ["J1", { option: true }],
  journey: async ({ browser, where }, use, info) => {
    info.skip(K3D && where in COMPOSE_ONLY, `${COMPOSE_ONLY[where]}, which is tried on compose only (deploy/DEPLOYMENT.md)`);
    const notes = new Set<string>();
    heard.by = (line, method) => {
      // Polling would bury the rest: of calls that only ask, one of a kind is enough.
      const kind = line.replace(/ trace .*/, "").replace(/\?.*? ->/, " ->");
      if (method === "GET" && notes.has(kind)) return;
      notes.add(kind);
      info.annotations.push({ type: "api", description: line });
    };
    const journey = new Journey(browser, where);
    await test.step("the shared setup", () => journey.begin());
    await use(journey);
    await test.step("at the end: everything runs, nobody is on the road, and nobody ever had two at once", () => journey.putBack());
  },
});

export { expect };
