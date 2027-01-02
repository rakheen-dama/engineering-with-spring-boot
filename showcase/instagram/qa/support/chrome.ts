import type { Browser, BrowserType } from "@playwright/test";

/** Google Chrome: Playwright's own Chromium has no video codecs. The laptop stays silent. */
export const CHROME = { channel: "chrome", args: ["--disable-audio-output"] };

/**
 * On macOS Chrome starts from a copy of itself that it makes for the purpose, and now and then that copy isn't whole ("Library not loaded", twice in about
 * 90 starts, several at once, 2027-01-02). That is no journey's failure: it is started again, three times at most. Any other error stays one.
 */
export async function launchChrome(chromium: BrowserType, ...args: string[]): Promise<Browser> {
  for (let time = 1; ; time++) {
    try {
      return await chromium.launch({ ...CHROME, args: [...CHROME.args, ...args] });
    } catch (e) {
      if (time === 3 || !/Library not loaded/.test((e as Error).message)) throw e;
      console.log("  Chrome's copy of itself wasn't whole: started again");
    }
  }
}
