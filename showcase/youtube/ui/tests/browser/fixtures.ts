import { expect, test as base, type Page } from "@playwright/test";
import { Mock, type MockClip } from "../../dev/mock.ts";

/** The player, as the video element itself tells it. */
export class Video {
  readonly page: Page;
  constructor(page: Page) {
    this.page = page;
  }
  get element() {
    return this.page.getByTestId("player");
  }
  now = () => this.element.evaluate((v: HTMLVideoElement) => ({ time: v.currentTime, paused: v.paused, ended: v.ended, width: v.videoWidth, height: v.videoHeight, length: v.duration }));
  reaches = (seconds: number) => expect.poll(async () => (await this.now()).time, { timeout: 20_000, message: `the clip reaches ${seconds} s`, intervals: [50] }).toBeGreaterThanOrEqual(seconds);
  runs = async () => {
    const { time } = await this.now();
    await this.reaches(time + 0.3);
  };
  jump = async (seconds: number) => {
    await this.element.evaluate((v: HTMLVideoElement, to) => void (v.currentTime = to), seconds);
    await expect.poll(async () => this.element.evaluate((v: HTMLVideoElement) => !v.seeking && v.readyState >= 2)).toBe(true);
  };
  trail = () => this.page.getByTestId("quality-trail").evaluate((t) => [...t.querySelectorAll<HTMLElement>("[data-quality]")].map((s) => ({ quality: s.dataset.quality!, from: Number(s.dataset.from), to: Number(s.dataset.to) })));
}

export interface Fixtures {
  mock: Mock;
  /** Opens the page as this person. */
  as: (person: string, path?: string, page?: Page) => Promise<Video>;
  /** What the page is allowed to complain about in the console; everything else fails the test. */
  expected: RegExp[];
}

export const test = base.extend<Fixtures>({
  expected: async ({}, use) => use([]),
  mock: async ({}, use) => {
    const mock = await new Mock().start();
    await use(mock);
    await mock.stop();
    expect(mock.violations, "the page and the mock kept to the contract").toEqual([]);
  },
  as: async ({ mock, page: first, expected }, use) => {
    const wrong: string[] = [];
    const watched = new Set<Page>();
    await use(async (person, path = "/", page = first) => {
      if (!watched.has(page)) {
        watched.add(page);
        page.on("pageerror", (e) => wrong.push(String(e)));
        page.on("console", (m) => {
          // Chrome writes down every answer of 400 and more by itself; whether one was right is for the test to say.
          if (m.type() === "error" && !/Failed to load resource/.test(m.text()) && !expected.some((r) => r.test(m.text()))) wrong.push(m.text());
        });
      }
      await page.addInitScript((id) => {
        if (location.protocol === "http:" && !sessionStorage.getItem("benchreel-person")) sessionStorage.setItem("benchreel-person", id);
      }, person);
      await page.goto(mock.origins.app + path);
      return new Video(page);
    });
    expect(wrong, "nothing in the console, and nothing against the content policy").toEqual([]);
  },
});

/** Opened with a click, as somebody would: then it plays by itself. */
export async function open(page: Page, clip: MockClip, from: "clip" | "pick-up" = "clip") {
  await page.getByTestId(`${from}-${clip.id}`).click();
  await expect(page.getByTestId("player")).toBeVisible();
}

export const reports = (mock: Mock, person = "ines") => mock.calls.filter((c) => c.method === "PUT" && c.path.endsWith("/position") && c.person === person);

export { expect };
