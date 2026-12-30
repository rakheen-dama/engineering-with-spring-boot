import { off } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

test.use({ viewport: { width: 1280, height: 860 } });

test("the searches with their offers, the free drivers and the regions; the map says what is asked for", async ({ meet, mock }) => {
  mock.matching = false;
  mock.seen.set("dee", { session: "s", seq: 1, place: off(300, 0), at: Date.now() });
  const ride = mock.past("ada", null, 0, "MATCHING", off(0, 0), off(3000, 2000));
  const offer = mock.offer(ride.rideId, "dee", { push: false });
  const gwen = await meet("/dispatch", "gwen");
  const { by, page } = gwen;
  await expect(by(`search-${ride.rideId}`)).toHaveAttribute("data-status", "MATCHING");
  await expect(by(`search-offer-${offer}`)).toHaveAttribute("data-outcome", "OPEN");
  await expect(by(`search-offer-${offer}`)).toHaveAttribute("data-driver", "dee");
  await expect(by("map-driver-dee")).toBeVisible();
  await expect(by("region-85bcc353fffffff")).toContainText("shard 2");
  await expect(by("free-drivers")).toContainText("1 free driver on this map, in 4 regions");
  await page.request.put(`${mock.origin}/api/driver/offers/${offer}`, { headers: { "X-Acting-As": "dee" }, data: { answer: "ACCEPT" } });
  await expect(by(`search-offer-${offer}`)).toHaveAttribute("data-outcome", "ACCEPTED", { timeout: 4_000 });
  await expect(by(`search-${ride.rideId}`)).toHaveAttribute("data-status", "MATCHED");
  await expect(by("map-driver-dee")).toHaveCount(0);
  const asked = () => mock.of("GET", "/api/dispatch/drivers").at(-1)!.query;
  const before = asked();
  await by("map").focus();
  for (let i = 0; i < 5; i++) await page.keyboard.press("ArrowRight");
  await expect.poll(asked).not.toBe(before);
  await expect(by("region-85bcc353fffffff")).toBeAttached(); // it doesn't go blank meanwhile
  await by("behind-the-scenes-toggle").click();
  await expect(by("fact-regions-asked")).toContainText("4 regions on 2 of 3 shards asked");
});

test("the city: drivers where the map is, the concert, partners off and on, and nothing of it when it is away", async ({ meet, mock }) => {
  const gwen = await meet("/dispatch?at=-26.2041,31.253867", "gwen");
  const { by } = gwen;
  await gwen.page.getByRole("link", { name: "Ride", exact: true }).click();
  await expect(gwen.page).toHaveURL(`${mock.origin}/`);
  await gwen.page.getByRole("link", { name: "Dispatch", exact: true }).click();
  await expect(gwen.page).toHaveURL(`${mock.origin}/dispatch`);
  await expect(by("map")).toHaveAttribute("data-centre", "-26.2041,31.253867");
  await by("city-count").fill("20");
  await by("send-drivers").click();
  await expect(by("city")).toHaveAttribute("data-on-duty", "20");
  expect(mock.of("POST", "/api/city/drivers")[0].body).toEqual({ count: 20, around: { lat: -26.2041, lng: 31.253867 }, radiusMetres: 1500, silentPercent: 20 });
  await expect(gwen.page.locator("[data-testid^=map-driver-sim-]")).toHaveCount(20);
  await by("concert").click();
  await expect(by("concert-now")).toContainText("60 matched");
  await by("concert").click();
  await expect(by("city-failure")).toContainText("The last concert's riders aren't settled yet.");
  for (const [testId, partner] of [["maps-switch", "maps"], ["push-switch", "push"]] as const) {
    await by(testId).click();
    await expect(by(testId)).toHaveAttribute("aria-checked", "false");
    expect(mock.city.partners[partner]).toBe(false);
    await by(testId).click();
    await expect(by(testId)).toHaveAttribute("aria-checked", "true");
  }
  await by("drivers-home").click();
  await expect(gwen.page.locator("[data-testid^=map-driver-sim-]")).toHaveCount(0);
  mock.down.city = true;
  await expect(by("city-not-answering")).toHaveText("The city isn't answering.");
  mock.down.location = true;
  await expect(by("drivers-unavailable")).toContainText("We can't say where drivers are right now.");
});

test("not for a rider", async ({ meet, mock }) => {
  const ada = await meet("/dispatch", "ada");
  await expect(ada.by("dispatchers-only")).toBeVisible();
  expect(mock.of("GET", /dispatch/)).toHaveLength(0);
});

test("a region's border is in sight wherever the map goes by itself: at the start and with a search on it", async ({ meet, mock }) => {
  mock.matching = false;
  mock.past("ada", null, 0, "MATCHING", off(0, 0), off(3000, 2000));
  const { page, by } = await meet("/dispatch", "gwen");
  const bordersInSight = async () => {
    const map = (await by("map").boundingBox())!;
    const all = await page.locator("[data-testid^=region-] polygon").evaluateAll((ps) => ps.map((p) => (p as SVGPolygonElement).getAttribute("points")!.split(" ").map((c) => c.split(",").map(Number))));
    let n = 0;
    for (const corners of all) corners.forEach(([x, y], i) => {
      const [u, v] = corners[(i + 1) % corners.length];
      for (let t = 0; t <= 1; t += 0.02) if (x + (u - x) * t > 0 && x + (u - x) * t < map.width && y + (v - y) * t > 0 && y + (v - y) * t < map.height) n++;
    });
    return n;
  };
  await expect.poll(bordersInSight).toBeGreaterThan(10);
  await page.getByRole("button", { name: "Show on the map" }).click();
  await expect(by("map-pickup")).toBeVisible();
  await expect.poll(bordersInSight).toBeGreaterThan(10);
  await by("behind-the-scenes-toggle").click();
  await page.waitForTimeout(300);
  expect((await by("map").boundingBox())!.height).toBeGreaterThan(200);
});
