import { expect, test as base, type Browser, type BrowserContext, type Page, type Request } from "@playwright/test";
import { Athlete, everyServiceIsReady, heard, type Activity } from "./api.ts";
import { ask, fromActivities, fromEfforts, untold, wrongNow, boardsOf, type Board } from "./boards.ts";
import { withClock } from "./clock.ts";
import { BASE_URL } from "./env.ts";
import { isEmpty, journalOf, type Journal as PhonesJournal } from "./journal.ts";
import { hangs, writeMarkerDown } from "./live.ts";
import { Rider } from "./rider.ts";
import { Fellmark, type Who } from "./screen.ts";
import { cameBack, container, containers, isRunning, kill, look, start, unwell, type Container } from "./stack.ts";
import { by, left, within } from "./wait.ts";

// What a journey works with. Whatever it did, passed or not, it ends with everything running, the friendships as they were, and
// the books right: every saved activity is counted exactly as it is.

/** One device: a browser context of its own, with somebody in front of it. */
export class Device {
  readonly context: BrowserContext;
  readonly who: Who;
  readonly athlete: Athlete;
  readonly name: string;
  page: Page;
  app: Fellmark;
  rider: Rider;
  /** Every /api request of its pages. */
  readonly asked: { at: number; method: string; path: string }[] = [];

  constructor(context: BrowserContext, page: Page, who: Who, name: string, rider: Rider) {
    [this.context, this.page, this.who, this.name, this.rider] = [context, page, who, name, rider];
    this.athlete = new Athlete(who);
    this.app = new Fellmark(page);
    context.on("request", (r: Request) => {
      const { pathname } = new URL(r.url());
      if (pathname.startsWith("/api/")) this.asked.push({ at: Date.now(), method: r.method(), path: pathname });
    });
  }

  /** What the app's journal says now. */
  journal = (): Promise<PhonesJournal> => journalOf(this.page);

  /** Presses start; returns the activity's id from the journal. */
  async start(options?: { type?: "RUN" | "RIDE"; share?: boolean }): Promise<string> {
    await this.app.choose(options);
    await this.press("start");
    return by(Date.now() + 5000, "the journal has the new recording", async () => {
      const { recordings } = await this.journal();
      return recordings.find((r) => r.status === "recording")?.activityId;
    }, 100);
  }
  press = (button: "start" | "pause" | "resume" | "finish") => this.rider.press(button, () => this.app.press(button));

  /** Another way of the same athlete: what the rider remembers begins anew. */
  async newRide() {
    this.rider = new Rider(this.context);
    await this.rider.arrive();
  }

  /** The tab dies without a warning: no unload handler runs, nothing is written any more. */
  async killTab(): Promise<number> {
    const page = this.page;
    const crashed = new Promise<void>((ok) => page.once("crash", () => ok()));
    const at = Date.now();
    page.goto("chrome://crash").catch(() => {});
    await Promise.race([crashed, new Promise((_, no) => setTimeout(() => no(new Error("setup: the tab didn't crash in 10 s")), 10_000))]);
    await page.close(); // what is left of it; Playwright can't give the device positions while it is there
    return at;
  }

  /** A new tab on the same device. */
  async openAgain(address = "/") {
    this.page = await this.context.newPage();
    this.app = new Fellmark(this.page);
    await this.app.open(address);
  }
}

export class Journey {
  readonly ada = new Athlete("ada");
  readonly ben = new Athlete("ben");
  readonly cleo = new Athlete("cleo");
  readonly dunja = new Athlete("dunja");
  private readonly devices: Device[] = [];
  private readonly down = new Set<string>();
  private readonly ends: (() => Promise<unknown>)[] = [];
  private readonly browser: Browser;
  /** How every container stood when the journey began, or when the journey itself started it again. */
  private stood: Container[] = [];
  private readonly crashed: string[] = [];

  constructor(browser: Browser) {
    this.browser = browser;
  }

  /** A browser context of its own with this person in front of it, opened online once. A phone gets positions from its rider. */
  async device(who: Who, { phone = who === "ada", clock = false } = {}): Promise<Device> {
    const name = `${this.devices.length + 1}-${who}`;
    const size = phone ? { width: 412, height: 915 } : { width: 1280, height: 900 };
    const context = await this.browser.newContext({
      baseURL: BASE_URL, viewport: size, locale: "en-GB", timezoneId: "Europe/London", permissions: phone ? ["geolocation"] : [],
      recordVideo: { dir: base.info().outputPath(`video-${name}`), size },
    });
    context.setDefaultTimeout(15_000); // without it a click that can't work waits for the journey's end
    if (clock) await withClock(context);
    await context.addInitScript(writeMarkerDown);
    const rider = new Rider(context);
    if (phone) await rider.arrive();
    const page = await context.newPage();
    const device = new Device(context, page, who, name, rider);
    this.devices.push(device);
    await device.app.open("/");
    await device.app.actAs(who);
    await device.app.workerIsReady();
    return device;
  }

  /** Done at the end in any case, the last one first. */
  afterwards(what: () => Promise<unknown>) {
    this.ends.push(what);
  }

  // ── Breaking things from outside ──

  /** Before anything is done: everything runs and is healthy, Kafka and storage too, which no service's readiness tells. */
  async begin(seconds = 30) {
    let wrong: string[] = [];
    await within(seconds, "every container runs and is healthy", async () => (wrong = unwell((this.stood = await containers()))).length === 0 && everyServiceIsReady(), 1000).catch((e) => {
      throw new Error(`setup: ${e.message}: ${wrong.join("; ")}`);
    });
  }

  /** The journey made the containers anew itself (`down` and `up`). */
  async lookAgain() {
    this.stood = await containers();
  }

  async kill(service: string): Promise<number> {
    // Until now nobody but itself can have ended it; from here on its start is ours.
    const mine = this.stood.filter((c) => c.name === container(service));
    this.crashed.push(...cameBack(mine, await look([container(service)])));
    this.down.add(service);
    const at = Date.now();
    await kill(service);
    expect(await isRunning(service), `${service} is down`).toBe(false);
    return at;
  }
  /** Returns when it was started, not when it was ready. */
  async start(service: string): Promise<number> {
    const at = Date.now();
    await start(service);
    this.down.delete(service);
    const [now] = await look([container(service)]);
    this.stood = this.stood.map((c) => (c.name === now.name ? now : c));
    return at;
  }

  // ── Often asked ──

  /** Everything saved is counted, and the boards show it: the moment to write down a "before". */
  async booksAreRight(seconds = 30) {
    let wrong: string[] = [];
    await within(seconds, "every saved activity is counted as it is", async () => (wrong = untold(await fromActivities(), await fromEfforts())).length === 0, 500).catch((e) => {
      throw new Error(`${e.message}\n  ${wrong.join("\n  ")}`);
    });
  }

  /** These boards equal the sums of what was saved, at the latest at `deadline`. */
  async boardsAreRight(deadline: number, boards: Board[] = boardsOf(), truth = fromActivities) {
    let wrong: string[] = [];
    await by(deadline, "the boards are right", async () => (wrong = await wrongNow(this.ada, boards, truth)).length === 0, 300).catch((e) => {
      throw new Error(`${e.message}\n  ${wrong.slice(0, 10).join("\n  ")}`);
    });
  }

  /** Every board says 503 with this code, at the latest at `deadline`. */
  async boardsSay(deadline: number, code: string) {
    await by(deadline, `every board says ${code}`, async () => (await Promise.all(boardsOf().map((b) => ask(this.ada, b)))).every((a) => a.answer.status === 503 && a.answer.body.code === code), 300);
  }

  /** The phone has nothing left to save, and its athlete finds the activity. Returns it as the server has it. */
  async saved(device: Device, activity: string, deadline: number): Promise<Activity> {
    const found = await by(deadline, "it is saved, and the journal is empty", async () => {
      const { status, body } = await device.athlete.call("GET", Athlete.path(device.who, activity));
      return status === 200 && isEmpty(await device.journal()) && (body as Activity);
    }, 200);
    await expect(device.app.onThisPhone(activity), "nothing of it waits on the phone any more").toHaveCount(0, { timeout: left(deadline + 1000) });
    return found;
  }

  // ── At the end ──

  /** Whatever the journey did or failed at. First what others need: containers and friendships. One failure doesn't keep the rest from being done. */
  async putBack() {
    const wrong: string[] = [];
    const attempt = (what: () => Promise<unknown>) => what().then(() => true, (e) => (wrong.push((e as Error).message), false));

    for (const service of [...this.down]) await attempt(() => this.start(service));
    let unwellNow: string[] = [];
    const whole = await attempt(() => within(120, "everything is there again, and every service ready", async () => (unwellNow = unwell(await containers())).length === 0 && everyServiceIsReady(), 1000).catch((e) => {
      throw new Error(`${e.message}: ${unwellNow.join("; ")}`);
    }));
    for (const end of this.ends.reverse()) await attempt(end);

    for (const device of this.devices) {
      await device.page.screenshot({ path: base.info().outputPath(`at-the-end-${device.name}.png`) }).catch(() => {}); // a killed tab has none
      const hung = await Promise.race([hangs(device.page), new Promise<[]>((r) => setTimeout(() => r([]), 2000))]).catch(() => []);
      if (hung.length) base.info().annotations.push({ type: "slow", description: `${device.name}: no frame for ${hung.map((h) => `${h.ms} ms`).slice(0, 10).join(", ")}` });
      await device.context.close().catch(() => {});
    }
    if (whole) {
      await attempt(() => this.booksAreRight(60));
      await attempt(() => this.boardsAreRight(Date.now() + 30_000));
    }
    // Last, so that it has seen all of it.
    await attempt(async () => {
      const back = [...this.crashed, ...cameBack(this.stood, await containers())];
      if (back.length) throw new Error(`no container ends by itself: ${back.join("; ")}`);
    });
    if (wrong.length) throw new Error(wrong.join("\n"));
  }
}

export const test = base.extend<{ journey: Journey }>({
  journey: async ({ browser }, use, info) => {
    const notes = new Set<string>();
    heard.by = (line, method) => {
      // Polling would bury the rest: of calls that only ask, one of a kind is enough.
      const kind = line.replace(/ trace .*/, "").replace(/\?.*? ->/, " ->");
      if (method === "GET" && notes.has(kind)) return;
      notes.add(kind);
      info.annotations.push({ type: "api", description: line });
    };
    const journey = new Journey(browser);
    await journey.begin();
    await use(journey);
    await test.step("at the end: everything runs, and every saved activity is counted once", () => journey.putBack());
  },
});

export { expect };
