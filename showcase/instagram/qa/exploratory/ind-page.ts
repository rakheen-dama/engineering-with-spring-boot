// What the independent QA scripts of the page share: a Chrome, a person in a context of their own, a picture of what they see, and a clean end.
import { mkdirSync } from "node:fs";
import { join } from "node:path";
import { chromium, type Browser, type BrowserContext } from "@playwright/test";
import { launchChrome } from "../support/chrome.ts";
import { BASE_URL, DOOR_URL } from "../support/env.ts";
import { Halfstop, type Who } from "../support/screen.ts";

export const PHONE = { width: 390, height: 844 }, DESK = { width: 1280, height: 860 };
export const shots = process.env.IND_SHOTS ?? join(import.meta.dirname, "..", "reports", "ind-shots");
mkdirSync(shots, { recursive: true });
export const sleep = (ms: number) => new Promise<void>((ok) => setTimeout(ok, ms));

export class Window extends Halfstop {
  dialogs: string[] = [];
  errors: string[] = [];
  shot = (name: string, full = false) => this.page.screenshot({ path: join(shots, `${name}.png`), fullPage: full });
  /** What a person reads on the screen, without "Behind the scenes". */
  reads = async () => (await this.page.locator("#main").innerText()).replace(/\s+/g, " ").trim();
  status = (draft: string) => this.draft(draft).getAttribute("data-status", { timeout: 1000 }).catch(() => null);
  choose = async (path: string) => this.by("new-file").setInputFiles(path);
}
export async function chrome(work: (browser: Browser) => Promise<void>) {
  const browser = await launchChrome(chromium);
  try {
    await work(browser);
  } finally {
    await browser.close();
  }
}
export const context = (browser: Browser, more: object = {}) => browser.newContext({ baseURL: BASE_URL, viewport: PHONE, locale: "en-GB", timezoneId: "Europe/London", ...more });
/** A tab, as this person. */
export async function tab(where: BrowserContext, who: Who, path = "/"): Promise<Window> {
  where.setDefaultTimeout(15_000);
  const w = new Window(await where.newPage());
  w.page.on("dialog", (d) => (w.dialogs.push(d.type()), void d.accept().catch(() => {})));
  w.page.on("console", (m) => m.type() === "error" && w.errors.push(m.text()));
  w.page.on("pageerror", (e) => w.errors.push(`thrown: ${e.message}`));
  await w.open("/people");
  await w.actAs(who);
  if (path !== "/people") await w.open(path);
  return w;
}
/** Every part to the upload door waits until it is let go. */
export async function holdParts(w: Window, letThrough = 0) {
  let go!: () => void;
  const gate = new Promise<void>((ok) => (go = ok));
  let seen = 0;
  const held: string[] = [];
  await w.page.route(`${DOOR_URL}/**`, async (route) => {
    if (route.request().method() === "PUT" && ++seen > letThrough) {
      held.push(new URL(route.request().url()).searchParams.get("partNumber")!);
      await gate;
    }
    await route.continue().catch(() => {});
  });
  return { go, held, count: () => seen };
}
