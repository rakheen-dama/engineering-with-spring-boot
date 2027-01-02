import { expect, test as base, type Browser } from "@playwright/test";
import { everyServiceIsReady, heard, Person } from "./api.ts";
import type { Cable } from "./cable.ts";
import { launchChrome } from "./chrome.ts";
import { errorsOf } from "./console.ts";
import { BASE_URL, VIDEO } from "./env.ts";
import { setFollows, type Follows } from "./follows.ts";
import { cameBack, container, containers, isRunning, kill, look, start, stop, unwell, type Container } from "./infra.ts";
import { Somebody } from "./people.ts";
import { becomes, partials, post, postAll, takeBack } from "./posting.ts";
import type { TestFile } from "./files.ts";
import { PEOPLE, type Who } from "./screen.ts";
import { Traffic } from "./traffic.ts";
import { within } from "./wait.ts";
import { History } from "./watching.ts";

// What a journey works with: ACCEPTANCE.md's shared setup before it, and whatever it did, passed or not, everything running again after it.

export const PHONE = { width: 412, height: 915 };
const everybody = Object.keys(PEOPLE) as Who[];

export class Journey {
  /** In every caption of this run of the journey, so that posts from before can't be taken for its own. */
  readonly tag: string;
  readonly people = Object.fromEntries(everybody.map((who) => [who, new Person(who)])) as Record<Who, Person>;
  private readonly browser: Browser;
  private readonly launch: (...args: string[]) => Promise<Browser>;
  private readonly here: Somebody[] = [];
  private readonly drafts: { by: Person; id: string }[] = [];
  private readonly down = new Set<string>();
  /** How every container stood when the journey began, or when the journey itself started it again. */
  private stood: Container[] = [];
  private readonly crashed: string[] = [];

  constructor(browser: Browser, launch: (...args: string[]) => Promise<Browser>, title: string) {
    [this.browser, this.launch] = [browser, launch];
    this.tag = `${title.split(" ")[0]} ${Date.now().toString(36)}`;
  }
  private readonly remember = (by: Person, id: string) => void this.drafts.push({ by, id });
  caption = (what: string) => `QA ${this.tag} ${what}`;

  // ── The shared setup ──

  /** Everything is there; these follow each other and nobody else among the five; the readers' feeds were opened once, and show it. */
  async begins(follows: Follows) {
    await base.step("the shared setup", async () => {
      let wrong: string[] = [];
      await within(60, "every container runs and is healthy, and every service is ready", async () => (wrong = unwell((this.stood = await containers()))).length === 0 && everyServiceIsReady(), 1000).catch((e) => {
        throw new Error(`setup: ${e.message}: ${wrong.join("; ")}`);
      });
      await setFollows(this.people, follows).catch((e) => {
        throw new Error(`setup: ${(e as Error).message}`);
      });
    });
  }
  /** Posts that have to be there before the journey: through the API. Their ids. */
  async has(who: Who, file: TestFile, whats: string[]): Promise<string[]> {
    return postAll(this.people[who], file, whats.map(this.caption), this.remember);
  }
  /** One post through the API, sent off. */
  async posts(who: Who, file: TestFile, what: string) {
    return post(this.people[who], file, this.caption(what), this.remember);
  }
  /** Until this draft says `posted`: the post's id, and when it was seen. */
  async posted(who: Who, draft: string, deadline: number, what = `${PEOPLE[who]}'s draft says posted`): Promise<{ id: string; seen: number }> {
    const now = await becomes(this.people[who], draft, "posted", deadline, what);
    return { id: now.postId!, seen: now.seen };
  }

  // ── People ──

  async person(who: Who, address = "/", { size = PHONE, ownBrowser = false, cable = undefined as Cable | undefined } = {}): Promise<Somebody> {
    const browser = ownBrowser ? await this.launch(...(cable ? [cable.argument] : [])) : this.browser;
    const number = this.here.length + 1;
    const context = await browser.newContext({
      baseURL: BASE_URL, viewport: size, deviceScaleFactor: 1, locale: "en-GB", timezoneId: "Europe/London",
      reducedMotion: "no-preference", // whatever this machine prefers: with less motion no video starts by itself
      ...(VIDEO ? { recordVideo: { dir: base.info().outputPath(`video-${number}-${who}`), size } } : {}),
    });
    context.setDefaultTimeout(15_000); // without it a click that can't work waits for the journey's end
    const history = await History.of(context);
    const page = await context.newPage();
    // In the report, for whoever reads it. An outage leaves errors here that are as they should be; one against the page's policy never is.
    errorsOf(page, (text) => {
      base.info().annotations.push({ type: "error in the console", description: `${who}: ${text}` });
      if (/Content Security Policy/.test(text)) console.log(`  ${who}'s console: ${text}`);
    });
    const somebody = new Somebody(who, context, page, await Traffic.of(page), history, this.remember, async () => {
      await page.screenshot({ path: base.info().outputPath(`at-the-end-${number}-${who}.png`) }).catch(() => {});
      await context.close().catch(() => {});
      if (ownBrowser) await browser.close();
    });
    this.here.push(somebody);
    await somebody.app.open("/people"); // not the feed: it is opened when the journey says so
    await somebody.app.actAs(who);
    await somebody.app.open(address);
    return somebody;
  }

  // ── Breaking things from outside ──

  private async end(service: string, how: "stop" | "kill"): Promise<number> {
    // Until now nobody but itself can have ended it; from here on its start is ours.
    const mine = this.stood.filter((c) => c.name === container(service));
    this.crashed.push(...cameBack(mine, await look([container(service)])));
    this.down.add(service);
    await (how === "stop" ? stop : kill)(service);
    expect(await isRunning(service), `setup: ${service} is down`).toBe(false);
    return Date.now();
  }
  kill = (service: string) => this.end(service, "kill");
  stop = (service: string) => this.end(service, "stop");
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

  // ── At the end ──

  /** Whatever the journey did or failed at. One failure doesn't keep the rest from being done. */
  async putBack() {
    const wrong: string[] = [];
    const attempt = (what: () => Promise<unknown>) => what().catch((e) => wrong.push((e as Error).message));

    for (const somebody of this.here) await attempt(() => somebody.close());
    for (const service of [...this.down]) await attempt(() => this.start(service));
    let unwellNow: string[] = [];
    await attempt(() => within(120, "everything is there again, and every service ready", async () => (unwellNow = unwell(await containers())).length === 0 && everyServiceIsReady(), 1000).catch((e) => {
      throw new Error(`${e.message}: ${unwellNow.join("; ")}`);
    }));
    await attempt(() => within(240, "nothing of the journey is in progress", async () => {
      return (await takeBack(this.drafts)).length === 0;
    }, 1000));
    // Last, so that it has seen all of it.
    await attempt(async () => {
      const back = [...this.crashed, ...cameBack(this.stood, await containers())];
      if (back.length) throw new Error(`no container ends by itself: ${back.join("; ")}`);
    });
    if (partials.gone) {
      const line = `${partials.gone} partial answer${partials.gone > 1 ? "s" : ""} that ${partials.gone > 1 ? "were" : "was"} whole when asked again`;
      console.log(`  ${line}`);
      base.info().annotations.push({ type: "partial", description: line });
      partials.gone = 0;
    }
    if (wrong.length) throw new Error(wrong.join("\n"));
  }
}

export const test = base.extend<{ journey: Journey }, { browser: Browser }>({
  browser: [async ({ playwright }, use) => {
    const browser = await launchChrome(playwright.chromium);
    await use(browser);
    await browser.close();
  }, { scope: "worker" }],
  journey: async ({ browser, playwright }, use, info) => {
    const notes = new Set<string>();
    heard.by = (line, method) => {
      // Polling would bury the rest: of calls that only ask, one of a kind is enough.
      const kind = line.replace(/ trace .*/, "").replace(/\?.*? ->/, " ->");
      if (method === "GET" && notes.has(kind)) return;
      notes.add(kind);
      info.annotations.push({ type: "api", description: line });
    };
    const journey = new Journey(browser, (...args) => launchChrome(playwright.chromium, ...args), info.title);
    await use(journey);
    await test.step("at the end: everything runs, nothing is left half done", () => journey.putBack());
  },
});

/** What a limit really took, for the report. */
export const took = (what: string, from: number, limit: number, somebody?: Somebody) => {
  const press = somebody?.app.sincePress;
  const line = `${what}: ${((Date.now() - from) / 1000).toFixed(1)} s of ${limit}${press ? `; the post was there ${press} ms after the press` : ""}`;
  console.log(`  ${line}`);
  base.info().annotations.push({ type: "took", description: line });
};
export { expect };
