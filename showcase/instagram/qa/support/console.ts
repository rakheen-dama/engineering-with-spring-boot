import type { Page } from "@playwright/test";

// What the browser's console calls an error.

/**
 * While Playwright records a trace it asks Chrome for the files behind `blob:` addresses, and the page's policy forbids it: an error that isn't the page's.
 * Chrome says "The request has been blocked" then; when the page's own script does the same, "The action has been blocked", and "Fetch API cannot load" after it.
 */
export const isOfTheTrace = (text: string, location: string) => location === "" && /^Connecting to 'blob:https?:[^']+' violates .*connect-src .*The request has been blocked\.\s*$/s.test(text);

/** Every error in a page's console from now on, also those nobody caught; not the trace's. */
export function errorsOf(page: Page, hear: (text: string) => void) {
  page.on("pageerror", (e) => hear(e.message));
  page.on("console", (m) => {
    if (m.type() === "error" && !isOfTheTrace(m.text(), m.location().url)) hear(m.text().trim());
  });
}
