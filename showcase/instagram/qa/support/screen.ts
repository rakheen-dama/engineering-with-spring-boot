import { expect, type Locator, type Page } from "@playwright/test";
import { wrongCorners, type Corner, type TestFile } from "./files.ts";
import { left, within } from "./wait.ts";

// Halfstop's pages. Everything the journeys assume about the UI is in this file: the addresses and test ids of contracts/README.md, "Names QA
// relies on". What those leave open is marked ASSUMED.

export const PEOPLE = { ana: "Ana", ben: "Ben", cleo: "Cleo", dan: "Dan", "the-gallery": "The Gallery" } as const;
export type Who = keyof typeof PEOPLE;

/** Straight or curly: the page may set either. */
export const says = (text: string) => new RegExp(text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&").replaceAll("'", "['’]"), "i");
export const TEXT = {
  someMissing: says("posts are missing"),
  notAPhoto: says("isn't a photo we can read"),
  tooLarge: says("too large"),
  tooLong: says("longer than 90 seconds"),
};

export interface PostOnPage {
  id: string;
  author: string;
  caption: string;
  /** In CSS pixels from the top of the window. */
  top: number;
  bottom: number;
}

export class Halfstop {
  readonly page: Page;

  constructor(page: Page) {
    this.page = page;
  }

  by = (id: string): Locator => this.page.getByTestId(id);
  /** Only while it can be seen: a text in something hidden is no text. */
  seen = (id: string): Locator => this.by(id).filter({ visible: true });
  async open(address: string) {
    await this.page.goto(address, { waitUntil: "domcontentloaded" });
  }
  /** Within the page, as a person goes: what it knows it still knows. ASSUMED: there is a link to these addresses, or one can go back to them. */
  async go(to: "/" | "/drafts" | "/people" | "/new" | `/people/${string}`) {
    await this.page.locator(`a[href="${to}"]`).filter({ visible: true }).first().click();
    await this.page.waitForURL((url) => url.pathname === to);
  }

  /** Somebody new is asked first, with a button `be-<person>` each. Later `switcher` is a <select> of the people's ids, and while an upload of this page runs it asks once more. */
  async actAs(who: Who) {
    const [welcome, switcher] = [this.seen(`be-${who}`), this.seen("switcher")];
    await within(15, "the page asks who this is, or says it", async () => (await welcome.count()) > 0 || (await switcher.count()) > 0, 50);
    if (await welcome.count()) await welcome.click();
    else await switcher.selectOption(who);
    await within(10, `the page acts as ${who}`, async () => {
      if (await this.seen("switch-sure").count()) await this.by("switch-go").click({ timeout: 1000 });
      return (await switcher.inputValue({ timeout: 1000 })) === who;
    }, 50);
  }

  // ── Feed ──

  post = (id: string): Locator => this.by("feed").getByTestId(`post-${id}`);
  /** The posts the feed shows, from top to bottom. */
  posts = (): Promise<PostOnPage[]> =>
    this.page.evaluate(() => [...document.querySelectorAll<HTMLElement>('[data-testid="feed"] [data-testid^="post-"]')].filter((e) => /^post-[0-9a-f]{8}-/.test(e.dataset.testid!) && e.checkVisibility()).map((e) => {
      const { top, bottom } = e.getBoundingClientRect();
      return { id: e.dataset.testid!.slice(5), author: e.dataset.author ?? "", caption: e.querySelector('[data-testid="caption"]')?.textContent?.trim() ?? "", top, bottom };
    }));
  /**
   * ACCEPTANCE.md: as soon as "N new posts" shows, it is pressed. So is "Your feed has changed", which somebody who has scrolled down gets
   * after a follow or an unfollow, and until it is pressed the page speaks of no new posts (contracts/feeds.md).
   */
  async pressNews() {
    for (const id of ["new-posts", "feed-changed"]) {
      const button = this.seen(id).first();
      const shows = await this.page.evaluate((id) => {
        const notice = [...document.querySelectorAll<HTMLElement>(`[data-testid="${id}"]`)].find((e) => e.checkVisibility());
        // What it speaks of: so many posts more than the one on top.
        return notice ? `${notice.dataset.count ?? ""} ${document.querySelector<HTMLElement>('[data-testid="feed"] [data-testid^="post-"]')?.dataset.testid ?? ""}` : null;
      }, id);
      const before = this.pressed.get(id);
      // Once: the notice stays until the page has what it asked for, and a second press would make it ask all over again. If it is still there after
      // 3 s, or the page has other posts by now, or it speaks of another number of them, it is a new one.
      if (shows === null) this.pressed.delete(id);
      else if (!before || before.shows !== shows || Date.now() - before.at > 3000) {
        const at = Date.now();
        await button.click({ timeout: 300 }).then(() => this.pressed.set(id, { at, shows }), () => {}); // it may just have gone
      }
    }
  }
  private readonly pressed = new Map<string, { at: number; shows: string }>();
  /** How long the page took from the last press of a notice to what was waited for, in ms; null if nothing was pressed for it. */
  sincePress: number | null = null;
  /** Once the page shows this; until then every notice of something new is pressed. A failure says what was there instead. */
  async shows<T>(deadline: number, what: string, look: (posts: PostOnPage[]) => T | undefined | null | false | Promise<T | undefined | null | false>): Promise<T> {
    let last: PostOnPage[] = [];
    const began = Date.now();
    let press: number | undefined;
    this.sincePress = null;
    return within(left(deadline, what) / 1000, what, async () => {
      await this.pressNews();
      press = Math.max(press ?? 0, ...[...this.pressed.values()].map((p) => p.at)) || undefined;
      const found = await look((last = await this.posts()));
      if (found && press && press >= began) this.sincePress = Date.now() - press;
      return found;
    }, 50).catch((e) => {
      throw new Error(`${(e as Error).message}; the page has ${last.length} posts${last.length ? `, from the top: ${last.slice(0, 6).map((p) => `"${p.caption}"`).join(", ")}` : ""}`);
    });
  }
  /** A turn of the wheel, most of a window long. */
  async scrollOn() {
    const { width, height } = this.page.viewportSize()!;
    await this.page.mouse.move(width / 2, height / 2);
    await this.page.mouse.wheel(0, height * 0.8);
  }
  async scrollToTheEnd(seconds: number) {
    await within(seconds, "the page has reached the feed's end", async () => {
      if (await this.seen("feed-end").count()) return true;
      await this.scrollOn();
    }, 60);
  }

  // ── A picture ──

  /** What the browser fetched and shows in this <img>, once it is there; what of it can be seen, as a person sees it. */
  async picture(img: Locator, deadline: number, what: string) {
    return within(left(deadline, what) / 1000, what, async () => {
      const is = await img.evaluate((e: HTMLImageElement) => ({ src: e.currentSrc, width: e.naturalWidth, height: e.naturalHeight, there: e.complete && e.naturalWidth > 0 }));
      return is.there && /^https?:/.test(is.src) && is;
    }, 50);
  }
  /** Upright on the screen: by its corners' colours, looked at where the picture really is inside its box. Empty if it is. */
  async notUpright(img: Locator): Promise<string[]> {
    await img.scrollIntoViewIfNeeded();
    const shown = (await img.screenshot({ animations: "disabled" })).toString("base64");
    const seen = await img.evaluate(async (e: HTMLImageElement, png) => {
      const box = e.getBoundingClientRect();
      const fit = getComputedStyle(e).objectFit;
      const scale = fit === "contain" ? Math.min(box.width / e.naturalWidth, box.height / e.naturalHeight) : Math.max(box.width / e.naturalWidth, box.height / e.naturalHeight);
      const [w, h] = fit === "fill" ? [box.width, box.height] : [Math.min(box.width, e.naturalWidth * scale), Math.min(box.height, e.naturalHeight * scale)];
      const bitmap = await createImageBitmap(new Blob([Uint8Array.from(atob(png), (c) => c.charCodeAt(0))], { type: "image/png" }));
      const canvas = new OffscreenCanvas(bitmap.width, bitmap.height).getContext("2d", { willReadFrequently: true })!;
      canvas.drawImage(bitmap, 0, 0);
      const at = (x: number, y: number) => [...canvas.getImageData(Math.round(((box.width - w) / 2 + w * x) * (bitmap.width / box.width)), Math.round(((box.height - h) / 2 + h * y) * (bitmap.height / box.height)), 1, 1).data.slice(0, 3)];
      // Where the page cuts some of the picture off, less of a corner is left: closer to the edge, then.
      const [x, y] = [e.naturalWidth * scale > box.width + 1, e.naturalHeight * scale > box.height + 1].map((cut) => (cut && fit !== "fill" ? 0.04 : 0.12));
      return { topLeft: at(x, y), topRight: at(1 - x, y), bottomLeft: at(x, 1 - y), bottomRight: at(1 - x, 1 - y) };
    }, shown) as Record<Corner, number[]>;
    return wrongCorners(seen);
  }

  // ── Posting ──

  /** The test id may be on the file input, or around it. */
  private async fileInput(at: Locator): Promise<Locator> {
    await expect(at).toBeAttached();
    return (await at.evaluate((e) => e instanceof HTMLInputElement)) ? at : at.locator("input[type=file]");
  }
  /** Chooses the file, writes the caption and presses Post. Returns the draft's id, and the moment of the press. */
  async newPost(file: TestFile, caption: string): Promise<{ draft: string; at: number; finished: Promise<number> }> {
    await this.open("/new");
    await (await this.fileInput(this.by("new-file"))).setInputFiles(file.path);
    await this.by("new-caption").fill(caption);
    const answer = this.page.waitForResponse((r) => r.request().method() === "POST" && new URL(r.url()).pathname === "/api/drafts", { timeout: 20_000 });
    const finished = this.finished();
    answer.catch(() => {});
    await expect(this.by("new-post")).toBeEnabled();
    const at = Date.now();
    await this.by("new-post").click();
    const response = await answer;
    expect(response.status(), "the draft is announced").toBe(201);
    return { draft: (await response.json()).id, at, finished };
  }
  /** When the page was told that the upload is complete (202). */
  finished(): Promise<number> {
    const answer = this.page.waitForResponse((r) => /^\/api\/drafts\/[^/]+\/finish$/.test(new URL(r.url()).pathname), { timeout: 120_000 }).then((r) => {
      expect(r.status(), "finishing the upload").toBe(202);
      return Date.now();
    });
    answer.catch(() => {}); // a page that is closed on purpose never hears it
    return answer;
  }

  // ── My drafts ──

  draft = (id: string) => this.by(`draft-${id}`);
  async goOnWith(id: string, file: TestFile) {
    await (await this.fileInput(this.draft(id).getByTestId("go-on"))).setInputFiles(file.path);
  }
}

