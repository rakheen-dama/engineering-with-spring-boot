import { expect, test as base, type Browser, type BrowserContext } from "@playwright/test";
import { board, desks, desksRest, everyServiceIsReady, heard, sheets, type SheetsAnswer } from "./api.ts";
import { BoardWatch, type Seen } from "./board-watch.ts";
import { Desk, last202, lastAcceptedAt, type Receipt } from "./desk.ts";
import { BASE_URL, K3D } from "./env.ts";
import { cameBack, container, containers, isRunning, kill, look, start, stop, unwell, type Container } from "./infra.ts";
import { Dueslip } from "./screen.ts";
import { closeShard, openShard } from "./shards.ts";
import { DAY, dateOf, dayStart, addDays, MINUTE } from "./times.ts";
import { calendarDifferences, differences, growthDifferences, totalDifferences, Truth, type Loan } from "./truth.ts";
import { named, within } from "./wait.ts";

// What a journey works with: ACCEPTANCE.md's shared setup before it, and whatever it did, passed or not, everything running and the desks at rest
// after it. All the while somebody looks at the four boards; at the end they may never have gone back in time or said of themselves what isn't so,
// and the journey's loans are compared once more.

export class Journey {
  readonly desk = new Desk("qa-1");
  readonly truth = new Truth();
  readonly watch = new BoardWatch();
  /** Ends whatever is still being handed in when the journey is over. */
  readonly over = new AbortController();
  private readonly pages: Dueslip[] = [];
  private readonly contexts: BrowserContext[] = [];
  private readonly down = new Set<string>();
  private readonly closed = new Set<number>();
  private readonly browser: Browser;
  /** How every container stood when the journey began, or when the journey itself started it again. */
  private stood: Container[] = [];
  private readonly crashed: string[] = [];
  /** What the boards and sheets said, and what the desks had handed in, when the journey began. */
  private before?: { boards: Seen[]; sheets: SheetsAnswer; desks: number };

  constructor(browser: Browser) {
    this.browser = browser;
  }

  // ── Pages ──

  /** A browser of its own, far from the network's time zone: the page must write the network's times all the same. */
  async open(address: string): Promise<Dueslip> {
    const size = { width: 1280, height: 900 };
    const context = await this.browser.newContext({ baseURL: BASE_URL, viewport: size, locale: "en-GB", timezoneId: "Asia/Tokyo", recordVideo: { dir: base.info().outputPath(`video-${this.pages.length + 1}`), size } });
    context.setDefaultTimeout(15_000); // without it a click that can't work waits for the journey's end
    this.contexts.push(context);
    const app = new Dueslip(await context.newPage());
    this.pages.push(app);
    if (/^\/(\?|$)/.test(address)) await app.openBoard(address);
    else await app.open(address);
    return app;
  }

  // ── Handing in ──

  /** One request until its 202, and into the truth. */
  async handIn(loans: Loan[], { desk = this.desk, key }: { desk?: Desk; key?: string } = {}): Promise<Receipt> {
    const receipt = await desk.handIn(loans, { key, signal: this.over.signal });
    this.truth.add(loans);
    return receipt;
  }
  /** "Counted within so many seconds": of each window the first snapshot that has them. The limit runs from the last 202, unless it is said from when. */
  counted(receipts: Receipt[], seconds: number, from = last202(receipts)): Promise<Seen[]> {
    return this.watch.counted(lastAcceptedAt(receipts), from + seconds * 1000, `counted within ${seconds} s`);
  }
  /** ACCEPTANCE.md's "exact", with those snapshots, once. */
  exact(snapshots: Seen[], why = "exact") {
    expect(snapshots.flatMap((s) => differences(s, this.truth)), why).toEqual([]);
  }
  /** Every answer from a moment on, until another: none was anything but a board with titles. */
  keptAnswering(from: number, to: number, why: string) {
    const asked = this.watch.seen.filter((s) => s.sent >= from && s.got <= to);
    expect(asked.length, `setup: the board was asked meanwhile (${why})`).toBeGreaterThan(4);
    expect([...new Set(asked.filter((s) => s.status !== 200).map((s) => `${s.window}: ${s.status} ${s.code}`))], why).toEqual([]);
  }

  // ── The shared setup ──

  async begin() {
    // Don't start a journey in the 5 minutes before midnight in the network's time zone.
    const midnight = dayStart(addDays(dateOf(Date.now()), 1));
    if (midnight - Date.now() < 5 * MINUTE && midnight - Date.now() < DAY) {
      console.log(`  waiting for midnight in the network's time zone: ${Math.ceil((midnight - Date.now()) / 1000)} s`);
      base.info().setTimeout(base.info().timeout + 6 * MINUTE);
      await named(midnight + 5000);
    }
    let wrong: string[] = [];
    await within(60, "every container runs and is healthy, and every service is ready", async () => (wrong = unwell((this.stood = await containers()))).length === 0 && everyServiceIsReady(), 1000).catch((e) => {
      throw new Error(`setup: ${e.message}: ${wrong.join("; ")}`);
    });
    await within(60, "setup: the desks lend nothing, and everything is handed in", desksRest, 1000);
    await within(60, "setup: the board is live", async () => (await board("ever", 1)).state === "live", 1000);
    // Somebody else's last loans are on the board, too: from here on only the journey changes it.
    const now = Date.now();
    const boards = await this.watch.counted(now, now + 30_000, "setup: what came before is counted");
    this.before = { boards, sheets: await this.sheets(now), desks: (await desks.now()).loans.handedIn };
  }

  /** The first list of sheets that is counted up to a moment. */
  private sheets = (from: number): Promise<SheetsAnswer> => within(30, "the list of sheets", async () => {
    const all = await sheets();
    return Date.parse(all.countedUpTo) > from && all;
  });

  // ── Breaking things from outside ──

  private async ours(service: string) {
    // Until now nobody but itself can have ended it; from here on its start is ours.
    this.crashed.push(...cameBack(this.stood.filter((c) => c.name === container(service)), await look([container(service)])));
    this.down.add(service);
  }
  /** SIGKILL. Returns the moments between which it died. */
  async kill(service: string): Promise<{ from: number; to: number }> {
    await this.ours(service);
    const from = Date.now();
    await kill(service);
    const to = Date.now();
    expect(await isRunning(service), `setup: ${service} is down`).toBe(false);
    return { from, to };
  }
  /** SIGTERM: it may finish what it does. */
  async stop(service: string): Promise<number> {
    await this.ours(service);
    await stop(service);
    expect(await isRunning(service), `setup: ${service} is down`).toBe(false);
    return Date.now();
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
  async closeShard(shard: number): Promise<number> {
    const at = Date.now();
    this.closed.add(shard);
    await closeShard(shard);
    return at;
  }
  async openShard(shard: number): Promise<number> {
    const at = Date.now();
    await openShard(shard);
    this.closed.delete(shard);
    return at;
  }
  /** Nobody has touched it, and it hasn't come back by itself. */
  async untouched(service: string) {
    expect(cameBack(this.stood.filter((c) => c.name === container(service)), await look([container(service)])), `${service} recovered without anyone touching it`).toEqual([]);
  }

  // ── At the end ──

  /** Whatever the journey did or failed at. One failure doesn't keep the rest from being done. */
  async putBack(passed: boolean) {
    const wrong: string[] = [];
    const attempt = (what: () => Promise<unknown>) => what().then(() => true, (e) => (wrong.push((e as Error).message), false));
    this.over.abort();
    for (const service of [...this.down]) await attempt(() => this.start(service));
    // Before waiting for anybody: loan-counter isn't ready without all four. Postgres itself may just have been started.
    for (const shard of [...this.closed]) await attempt(() => within(60, `shard ${shard} is open again`, () => this.openShard(shard)));
    let unwellNow: string[] = [];
    const whole = await attempt(() => within(120, "everything is there again, and every service ready", async () => (unwellNow = unwell(await containers())).length === 0 && everyServiceIsReady(), 1000).catch((e) => {
      throw new Error(`${e.message}: ${unwellNow.join("; ")}`);
    }));
    await attempt(() => within(90, "the desks are at rest again", desksRest, 1000));
    if (whole) await attempt(async () => {
      const now = Date.now();
      const last = await this.watch.counted(now, now + 60_000, "the board goes on at the end");
      const list = await this.sheets(now);
      const say = (what: string, all: string[]) => void (all.length && wrong.push(`${what}: ${all.join("; ")}`));
      const missing = [...last.filter((s) => s.incomplete).map((s) => s.window), ...list.sheets.filter((s) => s.status === "incomplete").map((s) => `${s.kind} ${s.id}`)];
      say("no board and no sheet is incomplete, but", missing);
      say("the sheets are those of the network's calendar, but", calendarDifferences(list));
      if (!passed) return; // then the truth isn't whole, or it has been said already
      say("the journey's loans are still as they were handed in at its end, but", last.flatMap((s) => differences(s, this.truth, { everyOne: false })));
      say("the totals grew by what was handed in, but", totalDifferences(this.before!.boards, last, this.truth, (await desks.now()).loans.handedIn - this.before!.desks));
      say("the sheets grew by what was handed in for them, but", growthDifferences(this.before!.sheets.sheets, list.sheets, this.truth));
    });
    await this.watch.stop();
    for (const [i, app] of this.pages.entries()) {
      await app.page.screenshot({ path: base.info().outputPath(`at-the-end-${i + 1}.png`) }).catch(() => {});
      await this.contexts[i].close().catch(() => {});
    }
    if (this.watch.problems.length) wrong.push(`no answer ever went back in time or said what isn't so: ${this.watch.problems.join("; ")}`);
    // Last, so that it has seen all of it.
    await attempt(async () => {
      const back = [...this.crashed, ...cameBack(this.stood, await containers())];
      if (back.length) throw new Error(`no container ends by itself: ${back.join("; ")}`);
    });
    if (wrong.length) throw new Error(wrong.join("\n"));
  }
}

/** Journeys that stop or kill a part, or close a shard. They are for compose: on k3d the app only has to show that it deploys and works. */
const BREAKS_SOMETHING = /^J[35678] /;

export const test = base.extend<{ composeOnly: void; journey: Journey }>({
  composeOnly: [async ({}, use, info) => {
    info.skip(K3D && BREAKS_SOMETHING.test(info.title), "it stops or kills a part, or closes a shard, which is tried on compose only (deploy/DEPLOYMENT.md)");
    await use();
  }, { auto: true }],
  journey: async ({ browser }, use, info) => {
    const notes = new Set<string>();
    heard.by = (method, path, status, trace) => {
      // Polling and bursts would bury the rest: one of a kind is enough, and everything that went wrong up to a hundred.
      const kind = `${method} ${path.replace(/\?.*/, "").replace(/qa-[^/]*/, "<title>")} -> ${status}`;
      if ((status < 300 && notes.has(kind)) || info.annotations.length > 100) return;
      notes.add(kind);
      info.annotations.push({ type: "api", description: `${kind}${trace ? ` trace ${trace}` : ""}` });
    };
    const journey = new Journey(browser);
    await test.step("the shared setup", () => journey.begin()).catch(async (e) => {
      await journey.watch.stop();
      throw e;
    });
    await use(journey);
    await test.step("at the end: everything runs, the desks rest, and the figures are still right", () => journey.putBack(info.status === "passed"));
  },
});

export { expect };
