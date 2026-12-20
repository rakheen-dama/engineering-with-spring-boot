import { expect, type Locator, type Page } from "@playwright/test";
import type { Type } from "./api.ts";
import { BASE_URL } from "./env.ts";
import { left } from "./wait.ts";

// Fellmark's pages. Everything the journeys assume about the UI is in this file: the test ids and addresses of contracts/README.md,
// "Names QA relies on", and where those leave something open, an assumption marked ASSUMED.

export const PEOPLE = { ada: "Ada", ben: "Ben", cleo: "Cleo", dunja: "Dunja" } as const;
export type Who = keyof typeof PEOPLE;
export type RecorderState = "ready" | "RECORDING" | "PAUSED" | "elsewhere";

/** Straight or curly: the page may set either. */
const says = (text: string) => new RegExp(text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&").replaceAll("'", "['’]"), "i");
export const TEXT = {
  waiting: says("On this phone, waiting for signal"),
  cantSeeYou: says("Friends can't see you right now"),
  noSignal: says("no signal since"),
  boardsAway: says("The leaderboards aren't available right now"),
  routeAway: says("The full route can't be loaded right now"),
  fromArchive: says("from the archive"),
};

export class Fellmark {
  readonly page: Page;

  constructor(page: Page) {
    this.page = page;
  }

  by = (id: string): Locator => this.page.getByTestId(id);

  // ── Who, and where ──

  /** Whose phone it is, on a device that nobody has used. ASSUMED: it asks first, with a button `be-<athlete>` each; then `switcher` shows the name. It outlives a reload. */
  async actAs(who: Who) {
    await this.by(`be-${who}`).click();
    await expect(this.by("switcher"), "the page acts as this person").toContainText(PEOPLE[who]);
  }

  /** Within the page, as a person goes: a recording goes on. ASSUMED: there is a link to each of these addresses. */
  async go(to: "/" | "/feed" | "/boards" | "/friends") {
    await this.page.locator(`a[href="${to}"]`).first().click();
    await expect(this.page).toHaveURL(new URL(to, BASE_URL).href);
  }

  async open(address: string) {
    await this.page.goto(address, { waitUntil: "domcontentloaded" });
  }

  /** The page's service worker is there and has the page: from now on it opens without a network. */
  async workerIsReady() {
    await this.page.evaluate(async () => {
      await navigator.serviceWorker.ready;
      if (!navigator.serviceWorker.controller) await new Promise((ok) => navigator.serviceWorker.addEventListener("controllerchange", ok, { once: true }));
    });
  }

  // ── Record ──

  recorder = () => this.by("recorder");
  state = async () => (await this.recorder().getAttribute("data-state")) as RecorderState | null;
  async expectState(state: RecorderState, timeout = 10_000) {
    await expect(this.recorder()).toHaveAttribute("data-state", state, { timeout });
  }

  /** ASSUMED: a checkbox, a switch, or a button with aria-pressed. */
  private async set(id: string, on: boolean) {
    const toggle = this.by(id);
    await expect(toggle).toBeVisible(); // `simulate` is there once the page knows that the demo is on: not seeing it yet doesn't mean it is off
    const is = () => toggle.evaluate((e) => (e instanceof HTMLInputElement ? e.checked : [e.getAttribute("aria-checked"), e.getAttribute("aria-pressed")].includes("true") || e.getAttribute("data-state") === "checked"));
    if ((await is()) !== on) await toggle.click();
    await expect.poll(is, { message: `${id} is ${on ? "on" : "off"}` }).toBe(on);
  }

  /** Everything before `start`: the type, whether friends may follow, and the browser's own positions instead of the simulated course. */
  async choose({ type = "RIDE" as Type, share = false } = {}) {
    await this.expectState("ready", 15_000);
    await this.set("simulate", false);
    await this.by(`type-${type}`).click();
    await this.set("share", share);
  }

  /** One of the recorder's buttons; returns once the recorder shows that it took it. */
  async press(button: "start" | "pause" | "resume" | "finish") {
    await this.by(button).click({ timeout: 1500 });
    if (button === "finish") await expect(this.recorder()).not.toHaveAttribute("data-state", /RECORDING|PAUSED/, { timeout: 1500 });
    else await this.expectState(button === "pause" ? "PAUSED" : "RECORDING", 1500);
  }

  /** What the page shows, in metres or seconds. ASSUMED: on an activity's page they are `activity-distance` and `activity-moving`. */
  async figure(which: "distance" | "moving-time" | "activity-distance" | "activity-moving"): Promise<number> {
    const value = await this.by(which).first().getAttribute("data-value");
    if (value === null || !Number.isFinite(Number(value))) throw new Error(`${which} has data-value ${value}`);
    return Number(value);
  }

  onThisPhone = (activity: string) => this.by(`on-this-phone-${activity}`);

  // ── Follow ──

  followState = () => this.by("follow-state");

  // ── Feed ──

  /** Ben's feed begins with his friends' activities. ASSUMED: `feed-friends` and `feed-mine` choose between the two. */
  inFeed = (activity: string) => this.by(`activity-${activity}`);

  // ── Activity ──

  /** ASSUMED: it asks again, and `confirm-delete` says yes. */
  async delete() {
    await this.by("delete").click();
    await this.by("confirm-delete").click();
  }

  async expectFullRoute(count: number, deadline: number) {
    await expect(this.by("route")).toHaveAttribute("data-kind", "full", { timeout: left(deadline) });
    await expect(this.by("route")).toHaveAttribute("data-points", String(count), { timeout: left(deadline) });
  }

  /** ASSUMED: `behind-the-scenes` is the panel, closed at first, and a button in it opens it. */
  async behindTheScenes(): Promise<Locator> {
    const panel = this.by("behind-the-scenes");
    const button = panel.locator("button[aria-expanded]").first();
    if ((await button.count()) && (await button.getAttribute("aria-expanded")) === "false") await button.click();
    return panel;
  }

  // ── Boards ──

  async expectBoardsAway(deadline: number) {
    await expect(this.by("board")).toHaveAttribute("data-state", "unavailable", { timeout: left(deadline) });
    await expect(this.page.getByText(TEXT.boardsAway).first()).toBeVisible({ timeout: left(deadline) });
  }
}
