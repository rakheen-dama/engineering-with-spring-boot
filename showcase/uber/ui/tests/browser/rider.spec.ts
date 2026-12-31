import { off } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

const [HOME, WORK, NEAR] = [off(0, 0), off(3000, 2000), off(400, 0)];

test("a ride, from the price to the trip, on both phones", async ({ meet, mock }) => {
  const dee = await meet("/drive", "dee");
  await dee.onDuty(NEAR);
  const ada = await meet("/", "ada");
  await ada.plan(HOME, WORK);
  const cents = await ada.by("price").getAttribute("data-cents");
  await ada.by("request").click();
  await expect(dee.by("offer")).toBeVisible({ timeout: 6_000 });
  await expect(dee.by("offer")).toContainText("Ada needs a ride");
  await expect(dee.by("offer")).not.toContainText("Destination");
  await expect(ada.by("asked")).toHaveAttribute("data-count", "1");
  await dee.by("accept").click();
  await expect(ada.by("driver-name")).toHaveText("Dee", { timeout: 4_000 });
  await expect(ada.by("driver-car")).toHaveText("Blue Toyota Corolla");
  await expect(ada.by("driver-plate")).toHaveText("KRB 104");
  const lat = () => ada.by("car").getAttribute("data-lat");
  const [first, ride] = [Number(await lat()), await ada.by("ride").getAttribute("data-ride")];
  await expect.poll(async () => Number(await lat()), { timeout: 12_000 }).toBeLessThan(first);
  await dee.by("pick-up").click();
  await expect(ada.by("ride")).toHaveAttribute("data-status", "PICKED_UP");
  await expect(ada.by("cancel")).toHaveCount(0);
  await dee.by("finish").click();
  await expect(ada.by("ride")).toHaveAttribute("data-status", "COMPLETED");
  await expect(dee.by("finished")).toBeVisible();
  for (const who of [ada, dee]) {
    await who.page.getByRole("link", { name: "Trips", exact: true }).first().click();
    await expect(who.by(`trip-${ride}`)).toHaveAttribute("data-cents", cents!);
    await expect(who.by(`trip-${ride}`)).toHaveAttribute("data-status", "COMPLETED");
  }
  // Dee's phone goes on under Trips: she is asked again.
  await ada.page.getByRole("link", { name: "Ride", exact: true }).click();
  await ada.ask(HOME, WORK);
  await expect.poll(() => mock.offers.length).toBe(2);
  await dee.page.getByRole("link", { name: "Drive", exact: true }).click();
  await expect(dee.by("offer")).toBeVisible();
});

test("the answer to a request is lost: the app asks again by itself with the same fare, and there is one ride", async ({ meet, mock }) => {
  const ada = await meet("/", "ada");
  await ada.plan(HOME, WORK);
  let lost = 0;
  mock.instead = ({ method, path }) => (method === "POST" && path === "/api/rides" && lost++ < 2 ? "lost" : undefined);
  await ada.by("request").dblclick();
  await expect(ada.by("ride")).toHaveAttribute("data-status", "MATCHING");
  const asked = mock.of("POST", "/api/rides");
  expect(asked.map((c) => c.status)).toEqual([201, 200, 200]);
  expect(new Set(asked.map((c) => c.body.fareId)).size).toBe(1);
  expect(asked[1].at - asked[0].at).toBeGreaterThanOrEqual(450);
  expect(asked[2].at - asked[1].at).toBeGreaterThanOrEqual(950);
  expect(mock.rides.size).toBe(1);
  await ada.by("behind-the-scenes-toggle").click();
  await expect(ada.by("fact-search").getByRole("link")).toHaveAttribute("href", `http://localhost:31127/namespaces/kerbline/workflows/ride-${mock.last().rideId}`);
});

test("no answer to a request at all: the app goes on looking, and shows the ride that is there without a press", async ({ meet, mock }) => {
  const ada = await meet("/", "ada");
  await ada.plan(HOME, WORK);
  mock.instead = ({ path }) => (path.startsWith("/api/rides") ? "lost" : undefined);
  await ada.by("request").click();
  await expect.poll(() => mock.of("POST", "/api/rides").length).toBe(4);
  await expect(ada.by("request")).toBeEnabled();
  await expect(ada.by("ride")).toHaveCount(0);
  mock.instead = null;
  await expect(ada.by("ride")).toHaveAttribute("data-ride", mock.last().rideId, { timeout: 4_000 });
  expect(mock.of("POST", "/api/rides"), "nothing was pressed or sent again").toHaveLength(4);
  await ada.by("cancel").click();
  await expect(ada.by("ride")).toHaveAttribute("data-status", "CANCELLED");
  await expect(ada.by("request"), "the price of that ride is used up").toHaveCount(0);
});

test("another tab asks with a price of its own: it gets the ride that is there; so does a page that is opened again", async ({ meet, mock }) => {
  const ada = await meet("/", "ada");
  const other = await ada.page.context().newPage();
  await other.goto(mock.origin);
  await other.getByTestId("pickup").fill("-26.2, 28.04");
  await other.getByTestId("destination").fill("-26.18, 28.09");
  await other.getByTestId("estimate").click();
  await expect(other.getByTestId("price")).toBeVisible();
  await ada.ask(HOME, WORK);
  await expect(ada.by("ride")).toBeVisible();
  await other.getByTestId("request").click();
  const { rideId } = mock.last();
  await expect(other.getByTestId("ride")).toHaveAttribute("data-ride", rideId);
  await expect(other.getByTestId("note")).toContainText("already have a ride");
  expect(mock.rides.size).toBe(1);
  await ada.page.reload();
  await expect(ada.by("ride")).toHaveAttribute("data-ride", rideId);
});

test("stop looking, a moment after a driver has accepted: the match stands, and can be cancelled", async ({ meet, mock }) => {
  mock.matching = false;
  const ada = await meet("/", "ada");
  await ada.ask(HOME, WORK);
  await expect(ada.by("cancel")).toHaveText("Stop looking");
  const ride = mock.last();
  await ada.page.request.put(`${mock.origin}/api/driver/offers/${mock.offer(ride.rideId, "finn")}`, { headers: { "X-Acting-As": "finn" }, data: { answer: "ACCEPT" } });
  await ada.by("cancel").click();
  await expect(ada.by("note")).toContainText("Your driver has just accepted");
  expect(mock.of("POST", /cancel$/).map((c) => [c.body.while, c.status])).toEqual([["MATCHING", 409]]);
  await expect(ada.by("ride")).toHaveAttribute("data-status", "MATCHED");
  await ada.by("cancel").click();
  await expect(ada.by("ride")).toHaveAttribute("data-status", "CANCELLED");
  await expect(ada.by("ride")).toContainText("You cancelled this ride");
  await expect(ada.by("estimate")).toBeEnabled();
});

test("no price: asked four times, then said, and the next one works; a price runs out, here and at the server", async ({ meet, mock }) => {
  const ada = await meet("/", "ada");
  mock.city.partners.maps = false;
  await ada.by("pickup").fill("-26.2, 28.04");
  await expect(ada.by("estimate")).toBeDisabled();
  await ada.by("destination").fill("-26.18, 28.09");
  await ada.by("estimate").click();
  await expect(ada.by("price-unavailable")).toContainText("We can't price this right now");
  expect(mock.of("POST", "/api/fares")).toHaveLength(4);
  mock.city.partners.maps = true;
  mock.times.fareMs = 1500;
  await ada.by("estimate").click();
  await expect(ada.by("price")).toBeVisible();
  await expect(ada.by("price-expired")).toBeVisible();
  await expect(ada.by("request")).toHaveCount(0);
  mock.times.fareMs = 600_000;
  await ada.by("estimate").click();
  await expect(ada.by("price")).toBeVisible();
  for (const f of mock.fares.values()) f.expiresAt = 0;
  await ada.by("request").click();
  await expect(ada.by("price-expired")).toBeVisible();
  // Another trip is another price.
  await ada.by("estimate").click();
  await expect(ada.by("price")).toBeVisible();
  await ada.by("destination").fill("-26.17, 28.09");
  await expect(ada.by("price")).toHaveCount(0);
});

test("nobody was found: a clear answer when the minute is over, and another try", async ({ meet, mock }) => {
  mock.times.matchMs = 3000;
  const ada = await meet("/", "ada");
  await ada.ask(HOME, WORK);
  await expect(ada.by("countdown")).toHaveText("2 s");
  await expect(ada.by("nobody-found")).toBeVisible({ timeout: 5_500 });
  await ada.by("estimate").click();
  await expect(ada.by("nobody-found")).toHaveCount(0);
  await expect(ada.by("price")).toBeVisible();
});

test("outages: the ride stays on the screen, the car is on its own, and it all comes back", async ({ meet, mock }) => {
  const ride = mock.past("ada", "dee", 1, "MATCHED", HOME, WORK);
  mock.seen.set("dee", { session: "s", seq: 1, place: NEAR, at: Date.now() });
  const ada = await meet("/", "ada");
  await expect(ada.by("car")).toBeVisible();
  mock.down.location = true;
  await expect(ada.by("car-unavailable")).toContainText("We don't know where the car is right now");
  await expect(ada.by("car")).toHaveCount(0);
  await expect(ada.by("ride")).toHaveAttribute("data-status", "MATCHED");
  mock.down.ride = true;
  await expect(ada.by("not-answering")).toContainText("Kerbline isn't answering. Your ride isn't lost.");
  await expect(ada.by("driver-name")).toHaveText("Dee");
  // Opened during the outage, it doesn't pretend that there is no ride.
  await ada.page.reload();
  await expect(ada.by("not-answering")).toBeVisible();
  await expect(ada.by("pickup")).toHaveCount(0);
  mock.down.ride = mock.down.location = false;
  await expect(ada.by("ride")).toHaveAttribute("data-ride", ride.rideId);
  await expect(ada.by("car")).toBeVisible();
  await expect(ada.by("not-answering")).toHaveCount(0);
  // A server that hangs is an outage too, and the car's answer doesn't hold up the ride's.
  mock.instead = ({ path }) => (path.endsWith("/car") ? "silence" : undefined);
  Object.assign(ride, { status: "PICKED_UP" });
  await expect(ada.by("ride")).toHaveAttribute("data-status", "PICKED_UP", { timeout: 4_000 });
});

test("the car glides within 2 s, and jumps for who wants less motion", async ({ meet, mock }) => {
  mock.past("ada", "dee", 1, "MATCHED", HOME, WORK);
  const seen = { session: "s", seq: 1, place: NEAR, at: Date.now() };
  mock.seen.set("dee", seen);
  const ada = await meet("/", "ada");
  const car = ada.by("car");
  await expect(car).toBeVisible();
  const drawn = () => car.locator("g").first().getAttribute("transform").then((t) => Number(/ ([\d.-]+)\)/.exec(t!)![1]));
  /** How far it is drawn right after the new place is known, of the whole way. */
  const moveTo = async (north: number) => {
    const before = await drawn();
    seen.place = off(north, 0);
    await expect(car).toHaveAttribute("data-lat", String(seen.place.lat));
    const at = await drawn();
    await ada.page.waitForTimeout(2300);
    return Math.abs(at - before) / Math.abs((await drawn()) - before);
  };
  expect(await moveTo(250)).toBeLessThan(0.7);
  await ada.page.emulateMedia({ reducedMotion: "reduce" });
  expect(await moveTo(100)).toBe(1);
});

test("by the map: a click for each place, a name, a drag that chooses nothing, and the keyboard alone", async ({ meet, mock }) => {
  const ada = await meet("/?at=-26.2041,28.448121", "ada");
  const { page, by } = ada;
  const box = (await by("map").boundingBox())!;
  const [x, y] = [box.x + box.width / 2, box.y + box.height / 2];
  await page.mouse.move(x + 60, y + 40);
  await page.mouse.down();
  await page.mouse.move(x, y, { steps: 5 });
  await page.mouse.up();
  await expect(by("pickup")).toHaveValue("");
  await page.getByRole("button", { name: "Back to where it was" }).click();
  await page.mouse.click(x, y);
  await expect(by("pickup")).toHaveValue(/^-26\.20[34]\d*, 28\.448\d*$/);
  const name = page.getByRole("button", { name: /^Choose / }).first();
  const called = (await name.getAttribute("aria-label"))!.replace("Choose ", "");
  await name.focus();
  await page.keyboard.press("Enter");
  await expect(by("destination")).toHaveValue(/^-26\.\d+, 28\.\d+$/);
  await expect(page.getByText(called, { exact: true }).last()).toBeVisible();
  // Typed by name, and on with Enter and Tab.
  await by("pickup").fill(called);
  await by("destination").fill("-26.19, 28.47");
  await page.keyboard.press("Enter");
  await expect(by("price")).toBeVisible();
  await page.keyboard.press("Tab");
  await expect(by("request")).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(by("ride")).toBeVisible();
  expect(mock.of("POST", "/api/fares")[0].body.destination).toEqual({ lat: -26.19, lng: 28.47 });
});

test("what isn't a place is said, not sent", async ({ meet }) => {
  const ada = await meet("/", "ada");
  await ada.by("pickup").fill("somewhere");
  await ada.by("destination").fill("-26.19, 28.47");
  await expect(ada.page.getByText("Type a latitude and a longitude")).toBeVisible();
  await expect(ada.by("pickup")).toHaveAttribute("aria-invalid", "true");
  await expect(ada.by("estimate")).toBeDisabled();
});

test("trips: page by page", async ({ meet, mock }) => {
  for (let i = 0; i < 23; i++) mock.past("ada", "dee", 10 + i, i % 2 ? "COMPLETED" : "CANCELLED", HOME, WORK, i % 2 ? null : "DRIVER");
  const ada = await meet("/trips", "ada");
  const trips = ada.page.locator("[data-testid^=trip-]");
  await expect(trips).toHaveCount(20);
  await expect(trips.first()).toContainText("The driver cancelled");
  await ada.by("more-trips").click();
  await expect(trips).toHaveCount(23);
  await expect(ada.by("more-trips")).toHaveCount(0);
});

test("choosing who you are: the first time, another one, a name nobody has yet, and not at all", async ({ meet, mock }) => {
  const nobody = await meet("/", null);
  await nobody.by("be-ada").click();
  await expect(nobody.by("switcher")).toContainText("Ada");
  await expect(nobody.by("pickup")).toBeVisible();
  await nobody.by("switcher").click();
  await nobody.by("person-gwen").click();
  await expect(nobody.page).toHaveURL(/\/dispatch$/);
  await nobody.page.reload();
  await expect(nobody.by("switcher")).toContainText("Gwen");
  expect(mock.calls.filter((c) => c.path.startsWith("/api/dispatch")).every((c) => c.as === "gwen")).toBe(true);

  mock.instead = ({ path }) => (path === "/api/rides/current" ? { status: 401, code: "person-unknown" } : undefined);
  const early = await meet("/", "ada");
  await expect(early.by("not-answering")).toContainText("Nobody has this name here yet");
  mock.instead = null;
  await expect(early.by("pickup")).toBeVisible();

  mock.demo = false;
  const off = await meet("/", "ada");
  await expect(off.by("switcher-off")).toBeVisible();
});

test("the panel: a person's own calls with their traces, and those the page repeats if one asks", async ({ meet }) => {
  const ada = await meet("/", "ada");
  await ada.ask(HOME, WORK);
  await expect(ada.by("ride")).toBeVisible();
  await ada.by("behind-the-scenes-toggle").click();
  await expect(ada.by("trace-link").first()).toHaveAttribute("href", /^http:\/\/localhost:31130\/trace\/[0-9a-f]{32}$/);
  const rows = ada.by("request-log-row");
  await expect(rows.filter({ hasText: "/api/fares" })).toHaveCount(1);
  await ada.page.waitForTimeout(4500);
  const own = await rows.count();
  await ada.by("all-calls").check();
  expect(await rows.count()).toBeGreaterThan(own);
  expect(await rows.count()).toBeLessThanOrEqual(20);
});

test("no screen is wider than a small phone", async ({ meet, mock }) => {
  mock.past("ada", "dee", 1, "MATCHED", HOME, WORK);
  for (const [path, who] of [["/", null], ["/", "ada"], ["/trips", "ada"], ["/drive", "dee"], ["/dispatch", "gwen"]] as const) {
    const someone = await meet(path, who);
    await someone.page.setViewportSize({ width: 320, height: 640 });
    await someone.page.waitForTimeout(400);
    expect(await someone.page.evaluate(() => document.documentElement.scrollWidth), `${path} as ${who}`).toBeLessThanOrEqual(320);
  }
});

const wait = (ms: number) => new Promise<void>((ok) => setTimeout(ok, ms));

test("the destination changes while its price is on the way: that price is nobody's, and the new trip can be priced at once", async ({ meet, mock }) => {
  mock.matching = false;
  const ada = await meet("/", "ada");
  mock.hold = ({ path }) => (path === "/api/fares" && mock.fares.size === 1 ? wait(1500) : undefined);
  await ada.by("pickup").fill("-26.2041, 28.0473");
  await ada.by("destination").fill("-26.177128, 28.087382");
  await ada.by("estimate").click();
  await expect.poll(() => mock.fares.size).toBe(1);
  await ada.by("destination").fill("-26.25, 28.01");
  await expect(ada.by("estimate")).toHaveText("See the price");
  await ada.page.waitForTimeout(2000);
  await expect(ada.by("price")).toHaveCount(0);
  await ada.by("estimate").click();
  await expect(ada.by("price")).toBeVisible();
  // Once a ride is asked for, the trip stands.
  mock.hold = ({ method, path }) => (method === "POST" && path === "/api/rides" ? wait(800) : undefined);
  await ada.by("request").click();
  await expect(ada.by("destination")).toBeDisabled();
  await expect(ada.by("ride")).toBeVisible();
  expect(mock.last().destination).toEqual({ lat: -26.25, lng: 28.01 });
});

test("an old answer about a cancelled ride comes after the next one was asked for, or before: it changes nothing", async ({ meet, mock }) => {
  mock.matching = false;
  for (const asksAgain of [true, false]) {
    const ada = await meet("/", "ada");
    await ada.ask(HOME, WORK);
    await expect(ada.by("cancel")).toBeVisible();
    const old = mock.last().rideId;
    let free = () => {};
    let held = false;
    mock.hold = ({ method, path }) => {
      if (method !== "GET" || path !== `/api/rides/${old}` || held) return undefined;
      held = true;
      return new Promise<void>((ok) => (free = ok));
    };
    await expect.poll(() => held).toBe(true);
    await ada.by("cancel").click();
    await expect(ada.by("ride")).toHaveAttribute("data-status", "CANCELLED");
    await ada.by("estimate").click();
    await expect(ada.by("price")).toBeVisible();
    if (asksAgain) {
      await ada.by("request").click();
      await expect(ada.by("ride")).toHaveAttribute("data-status", "MATCHING");
    }
    free();
    await ada.page.waitForTimeout(500);
    if (!asksAgain) {
      await expect(ada.by("price")).toBeVisible();
      await expect(ada.by("ride")).toHaveCount(0);
      continue;
    }
    const { rideId } = mock.last();
    await expect(ada.by("ride")).toHaveAttribute("data-ride", rideId);
    const looks = mock.of("GET", `/api/rides/${rideId}`).length;
    await expect.poll(() => mock.of("GET", `/api/rides/${rideId}`).length).toBeGreaterThan(looks + 1);
    await ada.by("cancel").click();
    await expect(ada.by("ride")).toHaveAttribute("data-status", "CANCELLED");
  }
});

test("the answer to `stop looking` hangs, and a driver has accepted: said at once, and the match can be cancelled", async ({ meet, mock }) => {
  mock.matching = false;
  const ada = await meet("/", "ada");
  await ada.ask(HOME, WORK);
  await expect(ada.by("cancel")).toBeVisible();
  let hung = 0;
  mock.instead = ({ path }) => (path.endsWith("/cancel") && !hung++ ? "silence" : undefined);
  await ada.by("cancel").click();
  await ada.page.request.put(`${mock.origin}/api/driver/offers/${mock.offer(mock.last().rideId, "finn")}`, { headers: { "X-Acting-As": "finn" }, data: { answer: "ACCEPT" } });
  await expect(ada.by("note")).toContainText("Your driver has just accepted", { timeout: 4_000 });
  await ada.by("cancel").click();
  await expect(ada.by("ride")).toHaveAttribute("data-status", "CANCELLED", { timeout: 2_000 });
});

test.describe("on a desk", () => {
  test.use({ viewport: { width: 1280, height: 860 } });
  test("behind the scenes takes its room from the map, which shows everything again, unless it was moved by hand", async ({ meet, mock }) => {
    mock.past("ada", "dee", 1, "MATCHED", off(300, -500), off(2600, 3100));
    mock.seen.set("dee", { session: "s", seq: 1, place: off(1300, 700), at: Date.now() });
    const { page, by } = await meet("/", "ada");
    await expect(by("car")).toBeVisible();
    const top = async () => (await by("behind-the-scenes").boundingBox())!.y;
    const inSight = async () => {
      const limit = await top();
      for (const id of ["map-pickup", "map-destination", "car"]) {
        const box = (await by(id).boundingBox())!;
        if (box.y < 56 || box.y + box.height > limit) return `${id} at ${box.y}`;
      }
      return "all";
    };
    await by("behind-the-scenes-toggle").click();
    await expect.poll(inSight).toBe("all");
    await by("behind-the-scenes-toggle").click();
    await expect.poll(async () => (await by("map").boundingBox())!.height).toBeGreaterThan(700);
    await by("map").focus();
    await page.keyboard.press("ArrowRight");
    const centre = await by("map").getAttribute("data-centre");
    await by("behind-the-scenes-toggle").click();
    await expect.poll(async () => (await by("map").boundingBox())!.height).toBeLessThan(700);
    await expect(by("map")).toHaveAttribute("data-centre", centre!);
  });
});
