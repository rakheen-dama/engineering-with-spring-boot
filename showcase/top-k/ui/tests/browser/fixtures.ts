import { expect, test as base, type Page } from "@playwright/test";
import { Mock } from "../../dev/mock.ts";

export interface Fixtures { mock: Mock; /** Opens the page; it is watched for errors. */ open: (address: string) => Promise<Page>; by: (testId: string) => ReturnType<Page["getByTestId"]> }

export const test = base.extend<Fixtures>({
  mock: async ({}, use) => {
    const mock = await new Mock().start();
    await use(mock);
    await mock.stop();
    expect(mock.violations, "the page and the mock kept to the contract").toEqual([]);
  },
  open: async ({ mock, page }, use) => {
    const wrong: string[] = [];
    page.on("pageerror", (e) => wrong.push(String(e)));
    // Chrome writes down every answer of 400 and more, and every lost connection, by itself.
    page.on("console", (m) => void (m.type() === "error" && !/Failed to load resource/.test(m.text()) && wrong.push(m.text())));
    await use(async (address) => {
      await page.goto(mock.origin + address);
      return page;
    });
    expect(wrong, "nothing in the console, and nothing against the content policy").toEqual([]);
  },
  by: async ({ page }, use) => use((testId) => page.getByTestId(testId)),
});
export { expect };
