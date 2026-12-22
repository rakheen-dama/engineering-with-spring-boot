import type { BrowserContext, Page } from "@playwright/test";

// A browser whose clock is wrong: Date, and the time of every position, as on a phone. Playwright's own clock would stop the timers
// and leave the positions' time as it is. Not shifted: performance.now(), which has no date, and the service worker, which needs none.

export async function withClock(context: BrowserContext) {
  await context.addInitScript(() => {
    const Real = Date;
    const own = window as any;
    let shift = 0;
    try {
      shift = Number(localStorage.getItem("qa-clock") ?? 0); // outlives a reload
    } catch {
      return; // about:blank
    }
    own.__setClock = (ms: number) => {
      shift = ms;
      localStorage.setItem("qa-clock", String(ms));
    };
    const now = () => Real.now() + shift;
    own.Date = new Proxy(Real, {
      construct: (target, args, as) => Reflect.construct(target, args.length ? args : [now()], as),
      apply: () => new Real(now()).toString(),
      get: (target, key) => (key === "now" ? now : Reflect.get(target, key)),
    });
    const timestamp = Object.getOwnPropertyDescriptor(GeolocationPosition.prototype, "timestamp")!.get!;
    Object.defineProperty(GeolocationPosition.prototype, "timestamp", { configurable: true, get() { return timestamp.call(this) + shift; } });
  });
}

export const setClock = (page: Page, ahead: number) => page.evaluate((ms) => (window as any).__setClock(ms), ahead);
