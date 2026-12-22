import { expect, test as base, type BrowserContext, type Page } from "@playwright/test";
import { Mock } from "../../dev/mock.ts";
import type { Entry, Stored } from "../../src/recorder/types.ts";

/** One phone: a browser context, and somebody who carries it. */
export class Phone {
  readonly context: BrowserContext;
  readonly mock: Mock;
  page: Page;
  /** What it was fed, as [lat, lon]. */
  fed: [number, number][] = [];
  private north = 54.6;

  constructor(mock: Mock, page: Page) {
    this.mock = mock;
    this.page = page;
    this.context = page.context();
  }

  /** Opens the page; the first time as this person. */
  async open(path = "/", person = "ada") {
    await this.page.addInitScript((id) => {
      if (location.protocol.startsWith("http") && !localStorage.getItem("fellmark-person")) localStorage.setItem("fellmark-person", id);
    }, person);
    await this.page.goto(this.mock.origin + path);
    return this.page;
  }

  /** Until the service worker has everything: from here on it opens without a network. */
  ready = () => this.page.evaluate(async () => {
    await navigator.serviceWorker.ready;
    while (!navigator.serviceWorker.controller) await new Promise((r) => setTimeout(r, 20));
  });

  /** A step of 16 m, and a moment for it to arrive. The recorder takes one a second. */
  async step(n = 1) {
    for (let i = 0; i < n; i++) {
      this.north = Math.round((this.north + 0.000144) * 1e6) / 1e6;
      this.fed.push([this.north, -3.13]);
      await this.context.setGeolocation({ latitude: this.north, longitude: -3.13, accuracy: 5 });
      await this.page.waitForTimeout(1060);
    }
  }

  async start({ type = "RIDE", share = false } = {}) {
    await this.page.getByTestId(`type-${type}`).click();
    await this.page.getByTestId("share").setChecked(share);
    await this.page.getByTestId("start").click();
    await expect(this.recorder).toHaveAttribute("data-state", "RECORDING");
  }

  get recorder() {
    return this.page.getByTestId("recorder");
  }

  /** As if the system had thrown the tab out: nothing in it runs to its end. */
  async kill() {
    const crashed = new Promise<void>((ok) => this.page.once("crash", () => ok()));
    this.page.goto("chrome://crash").catch(() => {});
    await crashed;
    await this.page.close(); // else every setGeolocation of the context fails on it
    this.page = await this.context.newPage();
  }

  journal = (): Promise<{ recordings: Stored[]; entries: Entry[] }> => this.page.evaluate(() => new Promise((ok, no) => {
    const open = indexedDB.open("fellmark", 1);
    open.onerror = () => no(open.error);
    open.onsuccess = () => {
      const tx = open.result.transaction(["recordings", "entries"]);
      const [recordings, entries] = [tx.objectStore("recordings").getAll(), tx.objectStore("entries").getAll()];
      tx.oncomplete = () => {
        open.result.close();
        ok({ recordings: recordings.result, entries: entries.result });
      };
    };
  }));
}

export interface Fixtures {
  mock: Mock;
  phone: Phone;
  /** Another phone, of somebody else. */
  another: () => Promise<Phone>;
}

export const test = base.extend<Fixtures>({
  mock: async ({}, use) => {
    const mock = await new Mock().start();
    await use(mock);
    await mock.stop();
    expect(mock.violations, "the page and the mock kept to the contract").toEqual([]);
  },
  phone: async ({ mock, context }, use) => {
    const wrong: string[] = [];
    context.on("weberror", (e) => wrong.push(String(e.error())));
    context.on("console", (m) => {
      // Chrome writes down every answer of 400 and more, and every lost connection, by itself.
      if (m.type() === "error" && !/Failed to load resource/.test(m.text())) wrong.push(m.text());
    });
    await use(new Phone(mock, await context.newPage()));
    expect(wrong, "nothing in the console, and nothing against the content policy").toEqual([]);
  },
  another: async ({ mock, browser }, use) => {
    const contexts: BrowserContext[] = [];
    await use(async () => {
      const context = await browser.newContext({ permissions: ["geolocation"] });
      contexts.push(context);
      return new Phone(mock, await context.newPage());
    });
    for (const c of contexts) await c.close();
  },
});

export { expect };
