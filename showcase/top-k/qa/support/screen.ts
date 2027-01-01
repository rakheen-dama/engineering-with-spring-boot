import { expect, type Locator, type Page } from "@playwright/test";
import { PageWatch } from "./page-watch.ts";
import { by } from "./wait.ts";

// Dueslip's pages. Everything the journeys assume about the UI is in this file and in page-watch.ts: the addresses and test ids of
// contracts/README.md, "Names QA relies on".

/** Straight or curly: the page may set either. */
export const plain = (text: string) => text.replace(/[’‘]/g, "'").replace(/\s+/g, " ").trim();

export class Dueslip {
  readonly page: Page;
  readonly watch: PageWatch;

  constructor(page: Page) {
    this.page = page;
    this.watch = new PageWatch(page);
  }
  by = (id: string): Locator => this.page.getByTestId(id);

  async open(address: string) {
    await this.page.goto(address, { waitUntil: "domcontentloaded" });
    await this.page.mouse.move(0, 0); // while the pointer is on the list, rows hold their places
  }
  /** A board, and somebody who watches it from its first figures on. */
  async openBoard(address: string) {
    await this.open(address);
    await expect(this.by("board"), "the page shows a board").toHaveAttribute("data-revision", /^[1-9]\d*$/, { timeout: 15_000 });
    await this.watch.begin();
  }

  number = async (id: string, attribute: string): Promise<number> => {
    const text = await this.by(id).getAttribute(attribute, { timeout: 2000 });
    if (!text || !/^\d+$/.test(text)) throw new Error(`${id} has ${attribute}="${text}"`);
    return Number(text);
  };
  /** The number in an attribute becomes this one, by then. */
  becomes = async (id: string, attribute: string, wanted: number | ((n: number) => boolean), deadline: number, why: string): Promise<number> => {
    let last: number | string = "nothing";
    await by(deadline, why, async () => {
      last = await this.number(id, attribute);
      return typeof wanted === "number" ? last === wanted : wanted(last);
    }).catch((e) => {
      throw new Error(`${e.message}; ${id} has ${attribute} = ${last}${typeof wanted === "number" ? `, not ${wanted}` : ""}`);
    });
    return Number(last);
  };
  text = async (id: string) => plain(await this.by(id).innerText({ timeout: 5000 }));
}
