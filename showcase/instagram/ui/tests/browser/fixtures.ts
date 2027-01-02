import { expect, test as base, type BrowserContext, type Page } from "@playwright/test";
import { Mock, type ApiCall } from "../../dev/mock.ts";

/** Somebody with a browser of their own. */
export class Someone {
  readonly page: Page;
  readonly mock: Mock;
  readonly person: string | null;
  constructor(mock: Mock, page: Page, person: string | null) {
    this.mock = mock;
    this.page = page;
    this.person = person;
  }
  by = (testId: string) => this.page.getByTestId(testId);
  open = (path: string) => this.page.goto(this.mock.origins.app + path);
  /** By the page's own links, without loading it again. */
  to = (name: string) => this.page.getByRole("navigation", { name: "Screens" }).getByRole("link", { name, exact: true }).click();
  /** The posts on the page, from the top. */
  posts = () => this.page.locator("article[data-testid^=post-]").evaluateAll((all) => all.map((a) => (a as HTMLElement).dataset.testid!.slice(5)));
  asked = (test: (c: ApiCall) => boolean) => this.mock.calls.filter((c) => c.person === this.person && test(c));
  /** A file under New post, and Post pressed. */
  async post(file: { name: string; mimeType: string; buffer: Buffer }, caption: string) {
    await this.by("new-file").setInputFiles(file);
    await this.by("new-caption").fill(caption);
    await this.by("new-post").click();
  }
}

export interface Fixtures {
  mock: Mock;
  /** Somebody, in a browser context of their own, whose page is watched for errors. */
  meet: (path: string, person: string | null, options?: Parameters<import("@playwright/test").Browser["newContext"]>[0]) => Promise<Someone>;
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
    await use(async (path, person, options = {}) => {
      const context = await browser.newContext({ viewport, colorScheme, locale: "en-GB", ...options });
      contexts.push(context);
      context.on("weberror", (e) => wrong.push(String(e.error())));
      // Chrome writes down every answer of 400 and more, and every lost connection, by itself; the edge that is away is one.
      context.on("console", (m) => void (m.type() === "error" && !/Failed to load resource|ERR_(EMPTY_RESPONSE|CONNECTION|INTERNET)|blocked by CORS policy/.test(m.text()) && wrong.push(m.text())));
      if (person) await context.addInitScript((id) => {
        if (location.protocol.startsWith("http") && !localStorage.getItem("halfstop-person")) localStorage.setItem("halfstop-person", id);
      }, person);
      const someone = new Someone(mock, await context.newPage(), person);
      await someone.open(path);
      return someone;
    });
    for (const c of contexts) await c.close();
    expect(wrong, "nothing in the console, and nothing against the content policy").toEqual([]);
  },
});

/** Bytes that are nobody else's. */
export const bytes = (size: number, seed = 1) => {
  const all = Buffer.alloc(size);
  for (let i = 0; i < size; i += 997) all[i] = (i * seed + (i >> 8)) % 251;
  return all;
};
export const MIB = 2 ** 20;
export { expect };
