import { expect, type Locator, type Page } from "@playwright/test";
import type { Name } from "./api";
import type { TestFile } from "./files";
import { Player } from "./watching";
import { left, within } from "./wait";

// Benchreel's pages. Everything the journeys assume about the UI is in this file: the test ids of contracts/README.md, and,
// where those leave something open, what PLAN.md ("Screens") says. Each such assumption is marked ASSUMED.

export interface Cell {
  quality: string;
  n: number;
  state: "waiting" | "running" | "done";
  tries: number;
}
export interface Stretch {
  quality: string;
  from: number;
  to: number;
}
export type Screen = "shelf" | "upload" | "bench";

const seconds = (text: string) => {
  const found = /(\d+):([0-5]\d)/.exec(text);
  return found && Number(found[1]) * 60 + Number(found[2]);
};

export class Benchreel {
  readonly player: Player;

  constructor(readonly page: Page) {
    this.player = new Player(page, page.getByTestId("player"));
  }

  // ── Who, and where ──

  /** ASSUMED: `switcher` opens a menu with an entry for each person that begins with their name. */
  async actAs(name: Name) {
    const switcher = this.page.getByTestId("switcher");
    await switcher.click();
    await this.page.locator("[role=menuitem], [role=menuitemradio], [role=option]").filter({ hasText: new RegExp(`^\\s*${name}`) }).click();
    await expect(switcher, "the page acts as this person").toContainText(name);
  }

  /** ASSUMED: the top bar's links are called Shelf, Upload and My bench. */
  async go(to: Screen) {
    const name = { shelf: /^shelf$/i, upload: /^upload$/i, bench: /^my bench$/i }[to];
    await this.page.getByRole("link", { name }).first().click();
    if (to === "shelf") await expect(this.page.getByTestId("shelf")).toBeAttached(); // an empty one may have no height
    if (to === "upload") await expect(this.page.getByTestId("upload-title")).toBeVisible();
  }

  // ── Shelf ──

  card = (id: string) => this.page.getByTestId(`clip-${id}`).first();
  pickUp = (id: string) => this.page.getByTestId(`pick-up-${id}`);

  /** The minute the shelf offers, in seconds. ASSUMED: "pick up at 0:48"; other times in the row (the clip's length) come after it. */
  async offered(id: string): Promise<number | null> {
    const offer = this.pickUp(id);
    if (!(await offer.isVisible())) return null;
    const text = await offer.innerText();
    return seconds(/\bat\s+\d+:\d\d/i.exec(text)?.[0] ?? text);
  }

  /** From the shelf to the clip. Returns when the click was, and a mark in the player's events from before it. */
  async open(id: string, from: "card" | "pick-up" = "card") {
    const target = from === "card" ? this.card(id) : this.pickUp(id);
    await expect(target).toBeVisible();
    const [since, at] = [await this.player.mark(), Date.now()];
    await target.click();
    await expect(this.player.video).toBeVisible({ timeout: left(at + 5000) });
    return { since, at };
  }

  /** Opens it from the shelf and has it play; if it doesn't begin by itself, with a click on the picture. Returns when it was opened. */
  async play(id: string, from: "card" | "pick-up" = "card") {
    const opened = await this.open(id, from);
    const began = async () => (await this.player.events()).slice(opened.since).some((e) => e.type === "play");
    await within(1, "it plays by itself", began, 50).catch(() => this.player.press("play"));
    return opened;
  }

  // ── Watch ──

  carriedOn = () => this.page.getByTestId("carried-on");
  notSaved = () => this.page.getByTestId("position-not-saved");
  cantLoad = () => this.page.getByTestId("cant-load");

  /** The strip of qualities that were shown. ASSUMED: each stretch has data-quality, data-from and data-to (seconds of the clip). */
  async trail(): Promise<Stretch[]> {
    return this.page.getByTestId("quality-trail").evaluate((trail) =>
      [...trail.querySelectorAll<HTMLElement>("[data-quality]")].map((s) => ({ quality: s.dataset.quality!, from: Number(s.dataset.from), to: Number(s.dataset.to) })));
  }

  // ── Upload ──

  /** Fills in the form and presses the button. Returns what the service said to it, and when the button was pressed. */
  async announce(file: TestFile, title: string, summary = ""): Promise<{ at: number; status: number; answeredAt: number; body: any }> {
    await this.go("upload");
    await this.page.getByTestId("upload-file").setInputFiles(file.path);
    await this.page.getByTestId("upload-title").fill(title);
    await this.page.getByTestId("upload-summary").fill(summary);
    const answer = this.page.waitForResponse((r) => r.request().method() === "POST" && new URL(r.url()).pathname === "/api/uploads", { timeout: 20_000 });
    const start = this.page.getByTestId("upload-start");
    await expect(start).toBeEnabled();
    const at = Date.now();
    await start.click();
    const response = await answer;
    return { at, status: response.status(), answeredAt: Date.now(), body: await response.json() };
  }

  /** The same, for an upload that is meant to work. `finished` is when the page was told that storage has it all. */
  async upload(file: TestFile, title: string, summary = ""): Promise<{ id: string; at: number; finished: Promise<number> }> {
    const finished = this.finished();
    const { at, status, body } = await this.announce(file, title, summary);
    expect(status, "the upload is opened").toBe(201);
    return { id: body.clipId, at, finished };
  }

  /** When the page was told that the upload is finished (202). The limit is only there so that nothing waits for ever. */
  finished(): Promise<number> {
    const answer = this.page.waitForResponse((r) => /^\/api\/uploads\/[^/]+\/finish$/.test(new URL(r.url()).pathname), { timeout: 120_000 }).then((r) => {
      expect(r.status(), "finishing the upload").toBe(202);
      return Date.now();
    });
    answer.catch(() => {}); // whoever needs it awaits it; a journey that closes the page doesn't
    return answer;
  }

  unfinished = (id: string) => this.page.getByTestId(`unfinished-${id}`);
  part = (n: number) => this.page.getByTestId(`part-${n}`);

  /** Chooses a file to go on with. ASSUMED: in the upload's row, a file input, or something to press that opens the chooser. */
  async goOnWith(id: string, file: TestFile) {
    const row = this.unfinished(id);
    await expect(row).toBeVisible();
    const input = row.locator("input[type=file]");
    if (await input.count()) return input.setInputFiles(file.path);
    const [chooser] = await Promise.all([this.page.waitForEvent("filechooser", { timeout: 10_000 }), row.getByRole("button", { name: /choose|go on/i }).click()]);
    await chooser.setFiles(file.path);
  }

  // ── My bench ──

  /** My bench, then the clip with its piece map. ASSUMED: a click on `clip-<id>` opens it. */
  async openOwn(id: string) {
    await this.go("bench");
    await this.card(id).click();
    await expect(this.page.getByTestId("clip-status").first()).toBeVisible();
  }

  statusOnBench = (id: string) => this.card(id).getByTestId("clip-status").or(this.card(id).and(this.page.locator("[data-status]"))).first();
  status = () => this.page.getByTestId("clip-status").first();

  async map(): Promise<Cell[]> {
    return this.page.locator('[data-testid^="piece-"]').evaluateAll((cells) => cells.flatMap((c) => {
      const el = c as HTMLElement;
      const found = /^piece-(\d{3}p)-(\d+)$/.exec(el.dataset.testid!);
      return found ? [{ quality: found[1], n: Number(found[2]), state: el.dataset.state as any, tries: Number(el.dataset.tries ?? 0) }] : [];
    }));
  }
}

/** 720p, then 240p, then something better again, with whatever lies between. */
export const fallsAndRises = (qualities: string[]) => /720p.*240p.*(480p|720p)/.test(qualities.join(" "));

export const done = (cells: Cell[]) => cells.filter((c) => c.state === "done").length;
export const tries = (cells: Cell[]) => cells.reduce((sum, c) => sum + c.tries, 0);
