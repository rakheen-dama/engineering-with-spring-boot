import type { Browser } from "@playwright/test";
import { UNDER_WAY } from "../support/api";
import { expect, test, type Journey } from "../support/fixtures";
import { destinationOf } from "../support/geo";
import { sql } from "../support/infra";
import { Driver, ridePage, Rider } from "../support/people";
import { Kerbline, type Who } from "../support/screen";
import { by, named, within } from "../support/wait";
import { audit, handedOver } from "./qa-audit";
import { Network } from "./qa-network";

// Independent QA: what pages do that journeys don't: two tabs, reloads, a network that drops or is slow, a wrong clock, somebody else chosen.
//   npx playwright test -c exploratory/playwright.config.ts qa-pages [-g <name>] [--repeat-each=2]

const SIZE = { width: 412, height: 915 };
const own: { networks: Network[]; close: (() => Promise<void>)[] } = { networks: [], close: [] };

/** Somebody whose browser reaches Kerbline through a network of their own. */
async function behind(browser: Browser, journey: Journey, who: Who, before: string | null = null) {
  const network = await new Network().begin();
  const context = await browser.newContext({ baseURL: network.address, viewport: SIZE, locale: "en-GB", timezoneId: "Europe/London" });
  context.setDefaultTimeout(15_000);
  if (before) await context.addInitScript(before);
  own.networks.push(network);
  own.close.push(async () => void (await context.close()));
  return { network, context, page: await context.newPage() };
}
async function rider(browser: Browser, journey: Journey, who: "ada" | "ben" | "cas", before?: string) {
  const { network, context, page } = await behind(browser, journey, who, before);
  const one = new Rider(context, page, who, journey.area);
  await one.app.open(ridePage(journey.area));
  await one.app.actAs(who);
  return Object.assign(one, { network });
}
async function driver(browser: Browser, journey: Journey, who: "dee" | "eli" | "finn", before?: string) {
  const { network, context, page } = await behind(browser, journey, who, before);
  const one = new Driver(context, page, who, journey.area).listen();
  await one.app.open("/drive");
  await one.app.actAs(who);
  return Object.assign(one, { network });
}
const status = async (journey: Journey, id: string) => (await journey.ride(id)).status;
const is = (journey: Journey, id: string, what: string, seconds = 10) => within(seconds, `the ride is ${what}`, async () => (await status(journey, id)) === what);
const said = (text: string) => console.log(`      ${text}`);
const words = async (app: Kerbline) => (await app.page.locator("main").innerText()).replace(/\s+/g, " ").slice(0, 400);

test.afterEach(async ({ journey }) => {
  for (const n of own.networks) n.open();
  for (const close of own.close.splice(0)) await close().catch(() => {});
  for (const n of own.networks.splice(0)) n.end();
  expect([...await audit(journey.since), ...await handedOver()], "the tables are right").toEqual([]);
});

test.describe("two tabs", () => {
  test.use({ where: "J1" });
  test("two tabs of one driver", async ({ journey, browser }) => {
    const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
    await dee.onDuty(300);
    const second = await dee.newTab("/drive");
    await expect(second.by("duty")).toHaveAttribute("data-state", "elsewhere");
    const { id, at } = await ada.rides();
    await dee.isAsked(id, at + 60_000);
    await expect(second.by("offer"), "the other tab shows no card").toBeHidden();
    await dee.app.by("accept").click();
    await ada.isMatched(id, at + 60_000);
    await dee.app.by("pick-up").click();
    await is(journey, id, "PICKED_UP");
    await dee.page.close();
    const closed = Date.now();
    await expect(second.by("duty"), "the second tab takes over").toHaveAttribute("data-state", "on", { timeout: 15_000 });
    await expect(second.ride(id, "PICKED_UP"), "and has the ride").toBeVisible();
    said(`the second tab took over after ${Date.now() - closed} ms`);
    await second.by("finish").click();
    await is(journey, id, "COMPLETED");
    const next = await ada.rides();
    const card = second.offer({ ride: next.id });
    await expect(card, "the next offer comes to the second tab").toBeVisible({ timeout: 20_000 });
    await second.by("decline").click();
    await ada.cancel();
    await journey.isCancelled(next.id);
  });

  test("two tabs of one driver, off duty in both: an offer's answer in the wrong one", async ({ journey, browser }) => {
    // Two windows that can't share a lock: another browser of the same driver.
    const [ada, one, two] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee"), await driver(browser, journey, "dee")];
    await one.onDuty(300);
    await two.onDuty(350);
    const { id, at } = await ada.rides();
    await Promise.all([one.isAsked(id, at + 60_000), two.isAsked(id, at + 60_000)]);
    await Promise.all([one.app.by("accept").click(), two.app.by("decline").click()]);
    await within(10, "it is decided", async () => (await journey.offers(id))[0].outcome);
    const [offer] = await journey.offers(id);
    said(`accept and decline from two phones: ${offer.outcome}`);
    if (offer.outcome === "ACCEPTED") {
      for (const d of [one, two]) await expect(d.app.ride(id), "both phones show the ride").toBeVisible({ timeout: 6000 });
      await two.app.by("pick-up").click();
      await expect(one.app.ride(id, "PICKED_UP")).toBeVisible({ timeout: 6000 });
      await one.app.by("finish").click();
      await expect(two.app.ride(id), "and both know the end").toBeHidden({ timeout: 6000 });
    } else await ada.cancel();
  });

  test("two tabs of one rider", async ({ journey, browser }) => {
    const ada = await rider(browser, journey, "ada");
    const second = await ada.newTab(ridePage(journey.area));
    const to = destinationOf(journey.area);
    await ada.app.askForPrice(journey.area, to);
    await second.askForPrice(journey.area, to);
    await Promise.all([ada.app.price(), second.price()]);
    await Promise.all([ada.app.by("request").click(), second.by("request").click()]);
    const [a, b] = [await ada.app.rideOnScreen(), await second.rideOnScreen()];
    expect(a, "both show the same ride").toBe(b);
    expect((await journey.rides("ada")).length, "one ride").toBe(1);
    await second.by("cancel").click();
    await journey.isCancelled(a);
    await expect(ada.app.by("countdown"), "the first tab stops looking, too").toBeHidden({ timeout: 4000 });
    said(await words(ada.app));
  });
});

test.describe("reloads", () => {
  test.use({ where: "J2" });
  test("a reload at every state", async ({ journey, browser }) => {
    const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
    await dee.onDuty(500);
    const again = (d: Driver | Rider) => d.page.reload({ waitUntil: "domcontentloaded" });
    await again(dee);
    await expect(dee.app.by("duty")).toHaveAttribute("data-state", "on", { timeout: 10_000 });
    await ada.getPrice();
    await again(ada);
    said(`after a reload with a price: ${await words(ada.app)}`);
    const first = await ada.rides();
    await again(ada);
    await ada.sees(first.id, "MATCHING", Date.now() + 5000);
    const offer = await dee.isAsked(first.id, first.at + 60_000);
    await again(dee);
    await expect(dee.app.offer({ offer }), "the offer is there again").toBeVisible({ timeout: 4000 });
    await dee.app.by("accept").click();
    await ada.isMatched(first.id, first.at + 60_000);
    for (const [state, button] of [["MATCHED", "pick-up"], ["PICKED_UP", "finish"]] as const) {
      await Promise.all([again(ada), again(dee)]);
      await ada.sees(first.id, state, Date.now() + 6000);
      await expect(dee.app.ride(first.id, state)).toBeVisible({ timeout: 6000 });
      await expect(dee.app.by("duty")).toHaveAttribute("data-state", "on");
      await dee.app.by(button).click();
      await is(journey, first.id, state === "MATCHED" ? "PICKED_UP" : "COMPLETED");
    }
    await again(ada);
    said(`Ada after a reload at the end: ${await words(ada.app)}`);
    // The press itself, and the page is gone at once.
    const next = await ada.rides();
    await dee.isAsked(next.id, next.at + 60_000);
    await dee.app.by("accept").click({ noWaitAfter: true });
    await again(dee);
    await within(12, "the yes counted or the offer is there still", async () => (await status(journey, next.id)) === "MATCHED" || (await dee.app.offer().isVisible()));
    said(`accept and reload at once: ${await status(journey, next.id)}`);
    if ((await status(journey, next.id)) === "MATCHED") await expect(dee.app.ride(next.id)).toBeVisible({ timeout: 6000 });
  });
});

test.describe("a rider's network", () => {
  test.use({ where: "J3" });
  for (const seconds of [5, 20, 40]) {
    test(`the answer to a request is lost, and the network is away for ${seconds} s`, async ({ journey, browser }) => {
      const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
      await dee.onDuty(300);
      await ada.getPrice();
      const heard = ada.page.waitForRequest((r) => r.method() === "POST" && new URL(r.url()).pathname === "/api/rides");
      ada.network.late = 2000;
      const pressed = Date.now();
      await ada.app.by("request").click();
      await heard;
      const row = await within(5, "the server has the ride", async () => (await journey.rides("ada"))[0], 50);
      ada.network.cut();
      ada.network.late = 0;
      dee.answers(row.id, "accept", pressed + 60_000).catch(() => {});
      await named(pressed + seconds * 1000);
      said(`offline: ${await words(ada.app)}`);
      ada.network.open();
      const back = Date.now();
      await is(journey, row.id, "MATCHED", 30);
      const shows = await expect(ada.app.ride(row.id)).toBeVisible({ timeout: 15_000 }).then(() => true, () => false);
      await ada.page.screenshot({ path: test.info().outputPath("ada-after.png") });
      said(shows ? `her page shows the ride ${Date.now() - back} ms after the network was back` : `15 s after the network was back her page still shows no ride, though Dee is on the way: ${await words(ada.app)}`);
      expect(shows, "Ada's page shows the ride she has, without anything pressed").toBe(true);
    });
  }
  test("the gateway dies when it has passed the request on, and is started again at once", async ({ journey, browser }) => {
    const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
    await dee.onDuty(300);
    await ada.getPrice();
    ada.network.late = 2000;
    const pressed = Date.now();
    await ada.app.by("request").click();
    const row = await within(5, "the server has the ride", async () => (await journey.rides("ada"))[0], 50);
    await journey.kill("gateway");
    ada.network.late = 0;
    await journey.start("gateway");
    dee.answers(row.id, "accept", pressed + 60_000).catch(() => {});
    await is(journey, row.id, "MATCHED", 60);
    const matched = Date.now();
    const shows = await expect(ada.app.ride(row.id)).toBeVisible({ timeout: 15_000 }).then(() => true, () => false);
    await ada.page.screenshot({ path: test.info().outputPath("ada-after.png") });
    said(shows ? `her page shows the ride ${Date.now() - matched} ms after the match` : `matched ${((matched - pressed) / 1000).toFixed(1)} s after the press; 15 s later her page shows no ride: ${await words(ada.app)}`);
    expect(shows, "Ada's page shows the ride she has, without anything pressed").toBe(true);
  });
  test("the network drops during the search and during the ride", async ({ journey, browser }) => {
    const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
    await dee.onDuty(300);
    const { id, at } = await ada.rides();
    await dee.isAsked(id, at + 60_000);
    ada.network.cut();
    await dee.app.by("accept").click();
    await expect(ada.app.seen("not-answering"), "she is told").toBeVisible({ timeout: 12_000 });
    await named(Date.now() + 15_000);
    ada.network.open();
    await ada.sees(id, "MATCHED", Date.now() + 5000, "Ada sees Dee within 5 s");
    await expect(ada.app.by("not-answering")).toBeHidden();
    // Now nothing breaks, but nothing gets through either.
    ada.network.stall();
    const stalled = Date.now();
    await dee.app.by("pick-up").click();
    await expect(ada.app.seen("not-answering"), "she is told").toBeVisible({ timeout: 30_000 });
    said(`told ${((Date.now() - stalled) / 1000).toFixed(1)} s after nothing got through any more`);
    await named(stalled + 30_000);
    ada.network.open();
    await ada.sees(id, "PICKED_UP", Date.now() + 8000, "Ada sees the pickup within 8 s");
    await dee.app.by("finish").click();
    await is(journey, id, "COMPLETED");
    await expect(ada.app.ride(id, "COMPLETED")).toBeVisible({ timeout: 6000 });
  });
  test("cancelling without a network", async ({ journey, browser }) => {
    const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
    await dee.onDuty(300);
    const { id, at } = await ada.rides();
    await dee.isAsked(id, at + 60_000);
    ada.network.cut();
    await ada.app.by("cancel").click();
    await named(Date.now() + 6000);
    said(`offline: ${await words(ada.app)}`);
    ada.network.open();
    await named(Date.now() + 5000);
    said(`back, the ride is ${await status(journey, id)}: ${await words(ada.app)}`);
    if ((await status(journey, id)) !== "CANCELLED") await ada.app.by("cancel").click();
    await journey.isCancelled(id);
  });
});

test.describe("a driver's network", () => {
  test.use({ where: "J4" });
  for (const how of ["cut", "stalled"] as const) {
    for (const seconds of [5, 20, 40]) {
      test(`Dee presses yes while her network is ${how} for ${seconds} s`, async ({ journey, browser }) => {
        const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
        await dee.onDuty(300);
        const { id, at } = await ada.rides();
        const offer = await dee.isAsked(id, at + 60_000);
        if (how === "cut") dee.network.cut();
        else dee.network.stall();
        const began = Date.now();
        await dee.app.by("accept").click();
        await named(began + seconds * 1000);
        said(`meanwhile: ${await words(dee.app)}`);
        dee.network.open();
        const back = Date.now();
        await within(10, "Dee's page and the tables agree", async () => {
          const row = (await journey.offers(id)).find((o) => o.id === offer)!;
          const ride = await dee.app.ride(id).isVisible();
          const card = await dee.app.offer().isVisible();
          const now = await dee.person.now();
          return row.outcome === "ACCEPTED" ? ride && !card : !ride && (now.offer !== null) === card;
        }, 200);
        said(`${Date.now() - back} ms later they agree: offer ${(await journey.offers(id)).find((o) => o.id === offer)!.outcome}, resting until ${(await dee.person.now()).restingUntil}: ${await words(dee.app)}`);
        await within(35, "Dee is found again (or on the ride)", async () => (await status(journey, id)) === "MATCHED" || (await journey.gwen.free(journey.area)).drivers.some((d) => d.driverId === "dee"), 500);
        await expect(dee.app.by("duty")).toHaveAttribute("data-state", "on", { timeout: 10_000 });
      });
    }
  }
  test("between the pickup and the end her network is away for 40 s", async ({ journey, browser }) => {
    const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
    await dee.onDuty(300);
    const { id, at } = await ada.rides();
    await dee.answers(id, "accept", at + 60_000);
    await ada.isMatched(id, at + 60_000);
    dee.network.cut();
    await dee.app.by("pick-up").click();
    const began = Date.now();
    await named(began + 38_000);
    said(`Dee: ${await words(dee.app)}`);
    said(`Ada: ${await words(ada.app)}`);
    await named(began + 40_000);
    dee.network.open();
    await expect(dee.app.by("duty")).toHaveAttribute("data-state", "on", { timeout: 10_000 });
    if ((await status(journey, id)) === "MATCHED") await dee.app.by("pick-up").click();
    await is(journey, id, "PICKED_UP");
    await dee.app.by("finish").click();
    await is(journey, id, "COMPLETED");
  });
  test("answers come 3 s late", async ({ journey, browser }) => {
    const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
    await dee.onDuty(300);
    dee.network.late = 3000;
    await named(Date.now() + 25_000);
    said(`a phone whose answers come 3 s late: duty ${await dee.app.by("duty").getAttribute("data-state")}, found: ${(await journey.gwen.free(journey.area)).drivers.map((d) => d.driverId)}`);
    const { id, at } = await ada.rides();
    const offer = await dee.sees(id, at + 60_000);
    await dee.app.by("accept").click();
    await is(journey, id, "MATCHED", 10);
    await expect(dee.app.ride(id)).toBeVisible({ timeout: 10_000 });
    expect((await journey.offers(id)).map((o) => o.id)).toContain(offer);
  });
});

test.describe("a wrong clock", () => {
  test.use({ where: "J6" });
  for (const hours of [1, -1]) {
    test(`clocks that are ${hours} h wrong`, async ({ journey, browser }) => {
      const wrong = `{ const by = ${hours} * 3600_000, Real = Date; globalThis.Date = class extends Real { constructor(...a) { if (a.length) super(...a); else super(Real.now() + by); } static now() { return Real.now() + by; } }; }`;
      const [ada, dee] = [await rider(browser, journey, "ada", wrong), await driver(browser, journey, "dee", wrong)];
      await dee.onDuty(300);
      await ada.getPrice();
      await expect(ada.page.getByText(/It stays \$/)).toContainText(/(9:\d\d|10:00)/);
      const { id, at } = await ada.request();
      await expect(ada.app.by("countdown")).toHaveText(/^(5\d|60) s$/);
      await dee.isAsked(id, at + 60_000);
      await expect(dee.app.by("offer-countdown")).toHaveText(/^([6-9]|10) s$/);
      await dee.app.by("accept").click();
      await ada.isMatched(id, at + 60_000);
      expect(await words(ada.app)).not.toMatch(/Last seen/);
      await dee.app.by("pick-up").click();
      await dee.app.by("finish").click();
      await is(journey, id, "COMPLETED");
      await ada.app.by("nobody-found").isHidden();
      said(await words(ada.app));
    });
  }
  test("a price that ran out while the page thought it was good", async ({ journey, browser }) => {
    const ada = await rider(browser, journey, "ada");
    await ada.getPrice();
    await sql("UPDATE fares SET expires_at = clock_timestamp() - interval '1 second' WHERE id = (SELECT id FROM fares WHERE rider_id = 'ada' ORDER BY expires_at DESC LIMIT 1)");
    await ada.app.by("request").click();
    await expect(ada.app.seen("price-expired")).toBeVisible();
    said(await words(ada.app));
    expect(await journey.rides("ada")).toHaveLength(0);
    await ada.app.by("estimate").click();
    await ada.app.price();
    await ada.request();
    await ada.cancel();
  });
});

test.describe("somebody else is chosen", () => {
  test.use({ where: "J7" });
  test("in the middle of a search, an offer, a yes, a ride", async ({ journey, browser }) => {
    const [ada, dee] = [await rider(browser, journey, "ada"), await driver(browser, journey, "dee")];
    await dee.onDuty(300);
    const { id, at } = await ada.rides();
    await ada.app.actAs("ben");
    await expect(ada.app.ride(), "Ben sees no ride of Ada's").toBeHidden();
    await expect(ada.app.by("pickup"), "nor her places").toHaveValue("");
    await ada.app.actAs("ada");
    await ada.sees(id, "MATCHING", Date.now() + 5000);
    const offer = await dee.isAsked(id, at + 60_000);
    await dee.app.actAs("eli");
    await within(5, "Dee's offer is declined, not left to run out", async () => (await journey.offers(id)).find((o) => o.id === offer)?.outcome === "DECLINED");
    await expect(dee.app.offer(), "Eli sees no card of Dee's").toBeHidden();
    await within(10, "Dee isn't found any more", async () => !(await journey.gwen.free(journey.area)).drivers.some((d) => d.driverId === "dee"));
    await dee.app.actAs("dee");
    said(`Dee again: ${await words(dee.app)}`);
    await dee.app.by("on-duty").click();
    await ada.app.by("cancel").click();
    await journey.isCancelled(id);

    const next = await ada.rides();
    await dee.isAsked(next.id, next.at + 60_000);
    await dee.app.by("accept").click({ noWaitAfter: true });
    await dee.app.actAs("eli");
    await named(Date.now() + 4000);
    said(`yes, and at once somebody else: the ride is ${await status(journey, next.id)}, offers ${(await journey.offers(next.id)).map((o) => o.outcome)}`);
    expect(await dee.app.ride().count(), "Eli doesn't see Dee's ride").toBe(0);
    await dee.app.actAs("dee");
    if ((await status(journey, next.id)) === "MATCHED") {
      await expect(dee.app.ride(next.id), "Dee has her ride").toBeVisible({ timeout: 6000 });
      said(`Dee again: ${await words(dee.app)}`);
      await dee.app.by("pick-up").click();
      await is(journey, next.id, "PICKED_UP");
      await dee.app.actAs("finn");
      await dee.app.actAs("dee");
      await expect(dee.app.by("duty"), "she is on duty again by herself").toHaveAttribute("data-state", "on", { timeout: 10_000 });
      await dee.app.by("finish").click();
      await is(journey, next.id, "COMPLETED");
    }
  });
  test("a rider presses the button and is somebody else at once", async ({ journey, browser }) => {
    const ada = await rider(browser, journey, "ada");
    await ada.getPrice();
    ada.network.late = 1500;
    await ada.app.by("request").click({ noWaitAfter: true });
    await ada.app.actAs("ben");
    await named(Date.now() + 5000);
    ada.network.late = 0;
    expect(await ada.app.ride().count(), "Ben has no ride").toBe(0);
    expect((await journey.rides("ben")).length).toBe(0);
    await ada.app.actAs("ada");
    const mine = (await journey.rides("ada")).filter((r) => UNDER_WAY.some((s) => s === r.status));
    said(`Ada has ${mine.length} ride under way`);
    if (mine.length) await by(Date.now() + 6000, "and sees it", () => ada.app.ride(mine[0].id).isVisible());
  });
});
