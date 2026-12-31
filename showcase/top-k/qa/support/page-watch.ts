import { setTimeout as sleep } from "node:timers/promises";
import type { Page } from "@playwright/test";
import type { BoardAnswer } from "./api.ts";

// Somebody who never takes their eyes off an open board. A script in the page looks at it after every change and ten times a second, and writes
// down every picture that differs from the one before; what is wrong with them is worked out here.

/** id, rank, loans, which element it is, and what is wrong with the look of it ("" if nothing). */
export type ShownRow = [id: string, rank: number, loans: number, element: number, blank: string];
export interface Picture {
  at: number;
  window: string;
  revision: number;
  countedUpTo: number;
  start: number;
  state: string;
  line: string;
  rows: ShownRow[];
}

/** Runs in the page. */
function lookOut() {
  const w = window as unknown as { __qa?: { pictures: unknown[] } };
  if (w.__qa) return;
  const pictures: unknown[] = [];
  w.__qa = { pictures };
  const numbers = new WeakMap<Element, { n: number; since: number }>();
  let [count, last] = [0, ""];
  const by = (id: string) => document.querySelector<HTMLElement>(`[data-testid="${id}"]`);
  const blank = (row: HTMLElement, id: string, loans: string, since: number) => {
    const walk = document.createTreeWalker(row, NodeFilter.SHOW_TEXT);
    const texts: string[] = [];
    while (walk.nextNode()) texts.push(walk.currentNode.textContent ?? "");
    const text = texts.join(" ");
    const box = row.getBoundingClientRect();
    if (!box.width || !box.height || !row.checkVisibility({ visibilityProperty: true })) return "it can't be seen";
    if (Date.now() - since > 500 && Number(getComputedStyle(row).opacity) < 0.05) return "it is transparent"; // a new row may fade in
    if (!loans || !texts.some((t) => new RegExp(`(?<!\\d)${loans}(?!\\d)`).test(t.replace(/[\s,.'’]/g, "")))) return `its number isn't there: "${text.slice(0, 60)}"`;
    if (!/\p{L}{2}/u.test(text) || (id.startsWith("qa-") && !text.includes(id))) return `its title isn't there: "${text.slice(0, 60)}"`;
    return "";
  };
  const look = () => {
    const [board, fresh, now] = [by("board"), by("freshness"), Date.now()];
    const rows = [...document.querySelectorAll<HTMLElement>('[data-testid^="row-"]')].map((row) => {
      if (!numbers.has(row)) numbers.set(row, { n: ++count, since: now });
      const [id, { n, since }] = [row.dataset.testid!.slice(4), numbers.get(row)!];
      return [id, Number(row.dataset.rank), Number(row.dataset.loans), n, blank(row, id, row.dataset.loans ?? "", since)];
    });
    rows.sort((a, b) => (a[1] as number) - (b[1] as number));
    const picture = {
      window: board?.dataset.window ?? "", revision: Number(board?.dataset.revision ?? 0), countedUpTo: Date.parse(board?.dataset.countedUpTo ?? "") || 0, start: Date.parse(board?.dataset.start ?? "") || 0,
      state: fresh?.dataset.state ?? "", line: (fresh?.textContent ?? "").replace(/\s+/g, " ").trim(), rows,
    };
    const text = JSON.stringify(picture);
    if (text !== last) pictures.push({ at: now, ...picture });
    last = text;
  };
  new MutationObserver(look).observe(document, { subtree: true, childList: true, characterData: true, attributeFilter: ["data-revision", "data-state", "data-rank", "data-loans", "data-window", "data-testid", "data-counted-up-to", "data-start"] });
  setInterval(look, 100);
  look();
}

const NEVER_TOLD = "the page was never told this revision";

/** What is wrong with the pictures: a row missing or blank, a title that changed its element, a board that went back. `answers`: what the page was told, by window and revision. */
export function flaws(pictures: Picture[], answers: Map<string, BoardAnswer>): string[] {
  const wrong: string[] = [];
  let before: Picture | undefined;
  for (const now of pictures) {
    if (!now.window) continue;
    const say = (what: string) => wrong.push(`${new Date(now.at).toISOString().slice(11, 23)}, ${now.window}, revision ${now.revision}: ${what}`);
    const told = answers.get(`${now.window} ${now.revision}`);
    for (const [id, , , , blank] of now.rows) if (blank) say(`the row of ${id} is blank: ${blank}`);
    if (told) {
      const shown = new Map(now.rows.map((r) => [r[0], r]));
      for (const t of told.titles.slice(0, 100)) {
        const row = shown.get(t.titleId);
        if (!row) say(`the row of ${t.titleId} (rank ${t.rank}) is missing`);
        else if (row[1] !== t.rank || row[2] !== t.loans) say(`${t.titleId} is shown at rank ${row[1]} with ${row[2]}, and is at ${t.rank} with ${t.loans}`);
      }
      if (now.rows.length > told.titles.length) say(`${now.rows.length} rows, and there are ${told.titles.length} titles`);
    } else if (now.revision) say(NEVER_TOLD);
    if (before?.window === now.window) {
      if (before.rows.length && !now.rows.length && !told) say("all rows are gone");
      const was = new Map(before.rows.map((r) => [r[0], r[3]]));
      for (const [id, , , element] of now.rows) if (was.has(id) && was.get(id) !== element) say(`${id} got another element`);
      if (now.revision < before.revision) say(`the revision fell from ${before.revision}`);
      if (now.countedUpTo < before.countedUpTo) say(`"counted up to" went back by ${before.countedUpTo - now.countedUpTo} ms`);
    }
    before = now;
  }
  return wrong.length > 12 ? [...wrong.slice(0, 12), `and ${wrong.length - 12} more`] : wrong;
}
/** How many titles changed their place while they stayed on the board. */
export function moves(pictures: Picture[]): number {
  let n = 0;
  pictures.forEach((now, i) => {
    const before = pictures[i - 1];
    if (!before || before.window !== now.window) return;
    const was = new Map(before.rows.map((r) => [r[0], r[1]]));
    n += now.rows.filter(([id, rank]) => was.has(id) && was.get(id) !== rank).length;
  });
  return n;
}

export class PageWatch {
  readonly answers = new Map<string, BoardAnswer>();
  /** Why an answer's body couldn't be read. */
  private readonly unread: string[] = [];
  private readonly page: Page;

  constructor(page: Page) {
    this.page = page;
    page.on("response", (r) => {
      const window = /^\/v1\/board\/([a-z0-9-]+)$/.exec(new URL(r.url()).pathname)?.[1];
      if (window && r.status() === 200) r.json().then((b: BoardAnswer) => this.answers.set(`${window} ${b.revision}`, b), (e: Error) => this.unread.push(e.message.split("\n")[0]));
    });
  }
  /** `flaws` of these pictures, once what the page was told is written down: it may have drawn an answer a moment before that. */
  async flaws(pictures: Picture[], seconds = 10): Promise<string[]> {
    const untold = () => pictures.filter((p) => p.window && p.revision && !this.answers.has(`${p.window} ${p.revision}`)).length;
    for (const until = Date.now() + seconds * 1000; untold() && Date.now() < until; ) await sleep(50);
    const wrong = flaws(pictures, this.answers);
    if (!untold() || !this.unread.length) return wrong;
    // Which revision it was nobody knows, so the page can't be blamed for one that is missing.
    return [`setup: what the page was told couldn't be read, ${this.unread.length} times: ${this.unread[0]}`, ...wrong.filter((w) => !w.endsWith(NEVER_TOLD))];
  }
  begin = () => this.page.evaluate(lookOut);
  /** Everything since `begin`. Fails if the page was loaded again meanwhile: then nobody has been watching. */
  pictures = (): Promise<Picture[]> =>
    this.page.evaluate(() => {
      const w = window as unknown as { __qa?: { pictures: unknown[] } };
      if (!w.__qa) throw new Error("the page was loaded again");
      return w.__qa.pictures as any;
    });
  now = async () => (await this.pictures()).at(-1)!;

  /** The first picture from a moment on that is like this; it must have been there by the deadline. */
  async until(deadline: number, what: string, is: (p: Picture) => boolean, from = 0): Promise<Picture> {
    for (;;) {
      const [pictures, over] = [await this.pictures(), Date.now() > deadline];
      // A picture lasts until the next one.
      const found = pictures.find((p, i) => p.at <= deadline && (pictures[i + 1]?.at ?? Infinity) > from && is(p));
      if (found) return found;
      if (over) {
        const p = pictures.at(-1)!;
        throw new Error(`the page, not in time: ${what}; it shows ${p.window}, revision ${p.revision}, ${p.state}: "${p.line}", first ${p.rows.slice(0, 3).map(([id, , n]) => `${id} ${n}`).join(", ")}`);
      }
      await this.page.waitForTimeout(100);
    }
  }
  since = async (from: number) => {
    const all = await this.pictures();
    return all.filter((_, i) => (all[i + 1]?.at ?? Infinity) > from);
  };
}
