import { expect, test as base, type BrowserContext, type Page } from "@playwright/test";
import { Mock } from "../../dev/mock.ts";
import { written, type Place } from "../../src/logic/geo.ts";

/** Somebody with a browser of their own. */
export class Someone {
  readonly page: Page;
  readonly mock: Mock;
  constructor(mock: Mock, page: Page) {
    this.mock = mock;
    this.page = page;
  }

  /** Opens the page; the first time in this browser as this person. */
  async open(path: string, person: string | null) {
    if (person) await this.page.addInitScript((id) => {
      if (location.protocol.startsWith("http") && !localStorage.getItem("kerbline-person")) localStorage.setItem("kerbline-person", id);
    }, person);
    await this.page.goto(this.mock.origin + path);
    return this.page;
  }
  by = (testId: string) => this.page.getByTestId(testId);

  async plan(from: Place, to: Place) {
    await this.by("pickup").fill(written(from));
    await this.by("destination").fill(written(to));
    await this.by("estimate").click();
    await expect(this.by("price")).toBeVisible();
  }
  async ask(from: Place, to: Place) {
    await this.plan(from, to);
    await this.by("request").click();
  }
  async onDuty(place: Place) {
    await this.by("my-place").fill(written(place));
    await this.by("on-duty").click();
    await expect(this.by("duty")).toHaveAttribute("data-state", "on");
  }
}

export interface Fixtures {
  mock: Mock;
  /** Somebody, in a browser context of their own, whose page is watched for errors. */
  meet: (path: string, person: string | null) => Promise<Someone>;
}

export const test = base.extend<Fixtures>({
  mock: async ({}, use) => {
    const mock = await new Mock().start();
    await use(mock);
    await mock.stop();
    expect(mock.violations, "the page and the mock kept to the contract").toEqual([]);
  },
  meet: async ({ mock, browser, viewport, colorScheme }, use) => {
    const contexts: BrowserContext[] = [];
    const wrong: string[] = [];
    await use(async (path, person) => {
      const context = await browser.newContext({ viewport, colorScheme, locale: "en-GB" });
      contexts.push(context);
      context.on("weberror", (e) => wrong.push(String(e.error())));
      // Chrome writes down every answer of 400 and more, and every lost connection, by itself.
      context.on("console", (m) => void (m.type() === "error" && !/Failed to load resource/.test(m.text()) && wrong.push(m.text())));
      const someone = new Someone(mock, await context.newPage());
      await someone.open(path, person);
      return someone;
    });
    for (const c of contexts) await c.close();
    expect(wrong, "nothing in the console, and nothing against the content policy").toEqual([]);
  },
});
export { expect };
