import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { expect, test } from "@playwright/test";

// The open question of PLAN.md: does Playwright's `route` see the page's own /api calls while a service worker is active? Yes, as long as the
// worker doesn't answer them itself: J3.1 rests on it. Each half is tried here, so a new Playwright or Chromium that changes it is noticed.

const worker = (answersApi: boolean) => `
  self.addEventListener("install", (e) => e.waitUntil(self.skipWaiting()));
  self.addEventListener("activate", (e) => e.waitUntil(clients.claim()));
  self.addEventListener("fetch", (e) => { if (e.request.mode === "navigate" || ${answersApi}) e.respondWith(fetch(e.request)); });`;

for (const answersApi of [false, true])
  test(`a worker that ${answersApi ? "answers /api itself" : "leaves /api alone"}`, async ({ browser }) => {
    const handled: string[] = [];
    const server = createServer((q, r) => {
      if (q.url!.startsWith("/api")) handled.push(`${q.method} ${q.headers["x-acting-as"]}`);
      r.setHeader("Content-Type", q.url === "/sw.js" ? "text/javascript" : "text/html").end(q.url === "/sw.js" ? worker(answersApi) : "<!doctype html>");
    });
    await new Promise<void>((ok) => server.listen(0, "127.0.0.1", ok));
    const context = await browser.newContext();
    try {
      const page = await context.newPage();
      await page.goto(`http://localhost:${(server.address() as AddressInfo).port}/`);
      await page.evaluate(async () => {
        await navigator.serviceWorker.register("/sw.js");
        if (!navigator.serviceWorker.controller) await new Promise((ok) => navigator.serviceWorker.addEventListener("controllerchange", ok, { once: true }));
      });
      let seen = 0;
      await page.route("**/api/**", async (route) => {
        if (++seen > 1) return route.continue();
        await route.fetch();
        await route.abort("connectionreset");
      });
      const put = () => page.evaluate(() => fetch("/api/x", { method: "PUT", headers: { "X-Acting-As": "ada" }, body: "{}" }).then((r) => r.status, () => "no answer"));
      const heard = [await put(), await put()];
      if (answersApi) expect({ seen, heard }, "page.route doesn't see what a worker answers").toEqual({ seen: 0, heard: [200, 200] });
      else expect({ seen, heard, handled }, "handled twice, and the first answer is lost").toEqual({ seen: 2, heard: ["no answer", 200], handled: ["PUT ada", "PUT ada"] });
    } finally {
      await context.close();
      server.close();
    }
  });
