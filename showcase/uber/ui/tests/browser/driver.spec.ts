import { off } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

const [HOME, WORK, NEAR] = [off(0, 0), off(3000, 2000), off(300, 0)];

test("on duty: the first ping at once, and it goes on under Trips and over a reload, without a press", async ({ meet, mock }) => {
  const dee = await meet("/drive", "dee");
  await dee.onDuty(NEAR);
  await expect.poll(() => mock.pings("dee").length).toBe(1);
  expect(mock.pings("dee")[0].body).toMatchObject({ seq: 1, ...NEAR });
  expect(mock.of("POST", "/api/driver/back")).toHaveLength(1);
  await dee.page.getByRole("link", { name: "Trips", exact: true }).click();
  mock.offer(mock.past("ada", null, 0, "MATCHING", HOME, WORK).rideId, "dee");
  await dee.page.reload();
  await expect.poll(() => mock.pings("dee").length).toBe(2);
  const [before, after] = mock.pings("dee").map((p) => p.body);
  expect(after).toMatchObject({ seq: 1, ...NEAR });
  expect(after.session).not.toBe(before.session);
  expect(mock.of("POST", "/api/driver/back")).toHaveLength(1);
  await dee.page.getByRole("link", { name: "Drive", exact: true }).click();
  await expect(dee.by("offer")).toBeVisible();
  await expect(dee.by("duty")).toHaveAttribute("data-pings", "1");
  await dee.by("behind-the-scenes-toggle").click();
  await expect(dee.by("fact-pings")).toContainText("1 ping instead of");
});

test("a refused ping goes out again after 2 s; after 10 s it is said, until one is taken", async ({ meet, mock }) => {
  mock.down.location = true;
  const dee = await meet("/drive", "dee");
  await dee.onDuty(NEAR);
  await expect(dee.by("duty")).toHaveAttribute("data-state", "not-found", { timeout: 13_000 });
  await expect(dee.by("duty")).toContainText("Riders can't find you right now");
  const pings = mock.pings("dee");
  expect(pings.map((p) => p.body.seq)).toEqual(pings.map((_, i) => i + 1));
  for (let i = 1; i < pings.length; i++) expect(Math.abs(pings[i].at - pings[i - 1].at - 2000)).toBeLessThan(400);
  mock.down.location = false;
  await expect(dee.by("duty")).toHaveAttribute("data-state", "on", { timeout: 3_000 });
});

test("the phone doesn't need the page: it pings on while the page's own thread stands still", async ({ meet, mock }) => {
  mock.down.location = true; // so that one is due every 2 s
  const dee = await meet("/drive", "dee");
  await dee.onDuty(NEAR);
  const from = Date.now();
  await dee.page.evaluate(() => {
    const until = performance.now() + 7_000;
    while (performance.now() < until);
  });
  expect(mock.pings("dee").filter((p) => p.at >= from && p.at < from + 7_000).length).toBeGreaterThanOrEqual(3);
});

test("silence: the offer ends, the driver rests, and I'm back; a no is just a no", async ({ meet, mock }) => {
  mock.matching = false;
  mock.times.offerMs = 2500;
  const eli = await meet("/drive", "eli");
  await eli.onDuty(NEAR);
  const ride = () => mock.past("ada", null, 0, "MATCHING", HOME, WORK).rideId;
  mock.offer(ride(), "eli");
  await expect(eli.by("offer-countdown")).toHaveText(/^[123] s$/);
  await expect(eli.by("offer-gone")).toHaveText("This offer has ended.");
  await expect(eli.by("resting")).toHaveText(/^You missed an offer\. No new ones until \d\d:\d\d\.$/);
  await eli.by("back").click();
  await expect(eli.by("resting")).toHaveCount(0);
  await expect(eli.by("offer-gone")).toHaveCount(0);
  mock.times.offerMs = 10_000;
  mock.offer(ride(), "eli");
  await eli.by("decline").click();
  await expect(eli.by("offer")).toHaveCount(0);
  expect(mock.offers.at(-1)!.said).toBe("DECLINED");
  await expect(eli.by("offer-gone")).toHaveCount(0);
});

test("too late, and the rider cancels before and after the match", async ({ meet, mock }) => {
  mock.matching = false;
  const dee = await meet("/drive", "dee");
  await dee.onDuty(NEAR);
  const ada = (id: string, status: "MATCHING" | "MATCHED") => dee.page.request.post(`${mock.origin}/api/rides/${id}/cancel`, { headers: { "X-Acting-As": "ada" }, data: { while: status } });
  const one = mock.past("ada", null, 0, "MATCHING", HOME, WORK);
  mock.offer(one.rideId, "dee");
  await expect(dee.by("offer")).toBeVisible();
  await ada(one.rideId, "MATCHING");
  await expect(dee.by("offer")).toHaveCount(0, { timeout: 4_000 });
  await expect(dee.by("offer-gone")).toBeVisible();
  await expect(dee.by("resting")).toHaveCount(0);

  const two = mock.past("ada", null, 0, "MATCHING", HOME, WORK);
  const offer = mock.offer(two.rideId, "dee");
  await expect(dee.by("offer")).toBeVisible();
  mock.offers.find((o) => o.offerId === offer)!.expiresAt = new Date(Date.now() - 1).toISOString();
  await dee.by("accept").click();
  await expect(dee.by("too-late")).toHaveText("Too late: this offer has ended.");
  await expect(dee.by("offer")).toHaveCount(0);

  mock.offer(two.rideId, "dee");
  await dee.by("accept").click();
  await expect(dee.by("ride")).toHaveAttribute("data-status", "MATCHED");
  await expect(dee.by("off-duty")).toHaveCount(0);
  await ada(two.rideId, "MATCHED");
  await expect(dee.by("ride-cancelled")).toHaveText("The rider has cancelled. You are free.", { timeout: 4_000 });
  await expect(dee.by("ride")).toHaveCount(0);
});

test("one tab at a time; the other one takes over when the first is gone", async ({ meet, mock }) => {
  const dee = await meet("/drive", "dee");
  await dee.onDuty(NEAR);
  const other = await dee.page.context().newPage();
  await other.goto(`${mock.origin}/drive`);
  await expect(other.getByTestId("duty")).toHaveAttribute("data-state", "elsewhere");
  await expect(other.getByTestId("on-duty")).toHaveCount(0);
  await expect(other.getByTestId("off-duty")).toHaveCount(0);
  await other.waitForTimeout(1500);
  expect(mock.streams.get("dee")!.size).toBe(1);
  await dee.page.close();
  await expect(other.getByTestId("duty")).toHaveAttribute("data-state", "on");
});

test("the push stream breaks: it is opened again, and an offer that was pushed meanwhile is found", async ({ meet, mock }) => {
  mock.matching = false;
  const dee = await meet("/drive", "dee");
  await dee.onDuty(NEAR);
  await expect.poll(() => mock.streams.get("dee")?.size).toBe(1);
  mock.cut();
  mock.offer(mock.past("ada", null, 0, "MATCHING", HOME, WORK).rideId, "dee");
  await expect(dee.by("offer")).toBeVisible({ timeout: 3_000 });
  expect(mock.of("GET", "/api/driver/push")).toHaveLength(2);
});

test("somebody else is chosen: off duty first, and a late offer is declined without a card; during a ride the phone just stops", async ({ meet, mock }) => {
  mock.matching = false;
  const dee = await meet("/drive", "dee");
  await dee.onDuty(NEAR);
  const choose = async (id: string) => {
    await dee.by("switcher").click();
    await dee.by(`person-${id}`).click();
  };
  await choose("ada");
  await expect(dee.by("pickup")).toBeVisible();
  await expect.poll(() => mock.of("POST", "/api/driver/off-duty", "dee").length).toBe(1);
  mock.offer(mock.past("ben", null, 0, "MATCHING", HOME, WORK).rideId, "dee");
  await expect.poll(() => mock.offers[0].said).toBe("DECLINED");
  await expect.poll(() => mock.streams.get("dee")!.size, { timeout: 12_000 }).toBe(0);
  expect(await dee.page.evaluate(() => localStorage.getItem("kerbline.duty.dee"))).toBeNull();

  await choose("dee");
  await expect(dee.by("duty")).toHaveAttribute("data-state", "off");
  await dee.onDuty(NEAR);
  mock.offer(mock.past("ben", null, 0, "MATCHING", HOME, WORK).rideId, "dee");
  await dee.by("accept").click();
  await expect(dee.by("ride")).toBeVisible();
  await choose("ada");
  await expect.poll(() => mock.streams.get("dee")!.size).toBe(0);
  expect(mock.of("POST", "/api/driver/off-duty", "dee")).toHaveLength(1);
  const pings = mock.pings("dee").length;
  await choose("dee");
  await expect(dee.by("ride")).toHaveAttribute("data-status", "MATCHED");
  await expect(dee.by("duty")).toHaveAttribute("data-state", "on");
  await expect.poll(() => mock.pings("dee").length).toBeGreaterThan(pings);
});

test("outages: the ride stays, and what the driver presses is asked until it is answered", async ({ meet, mock }) => {
  mock.past("ada", "dee", 1, "MATCHED", HOME, WORK);
  const dee = await meet("/drive", "dee");
  await expect(dee.by("ride-off-duty")).toBeVisible();
  await dee.by("map").click();
  await dee.by("on-duty").click();
  await expect(dee.by("duty")).toHaveAttribute("data-state", "on");
  mock.down.ride = true;
  await expect(dee.by("not-answering")).toBeVisible();
  await dee.by("pick-up").click();
  await dee.page.waitForTimeout(700);
  mock.down.ride = false;
  await expect(dee.by("finish")).toBeVisible();
  expect(mock.of("POST", /pickup$/).length).toBeGreaterThan(1);
  await expect(dee.by("not-answering")).toHaveCount(0);
});

for (const [what, instead] of [["refused", { status: 409, code: "ride-closed" }], ["accepted", undefined]] as const)
  test(`somebody else is chosen while an acceptance is under way, and it is ${what}`, async ({ meet, mock }) => {
    mock.matching = false;
    const dee = await meet("/drive", "dee");
    await dee.onDuty(NEAR);
    const ride = mock.past("ben", null, 0, "MATCHING", HOME, WORK);
    mock.offer(ride.rideId, "dee");
    await expect(dee.by("offer")).toBeVisible();
    mock.instead = ({ method }) => (method === "PUT" ? instead : undefined);
    mock.hold = ({ method }) => (method === "PUT" ? new Promise((ok) => setTimeout(ok, 1000)) : undefined);
    await dee.by("accept").click();
    await dee.by("switcher").click();
    await dee.by("person-ada").click();
    await expect(dee.by("pickup")).toBeVisible();
    await expect.poll(() => mock.streams.get("dee")!.size, { timeout: 15_000 }).toBe(0);
    const off = mock.of("POST", "/api/driver/off-duty", "dee").length;
    const kept = await dee.page.evaluate(() => localStorage.getItem("kerbline.duty.dee"));
    expect([off, kept !== null]).toEqual(what === "refused" ? [1, false] : [0, true]);
    await dee.by("switcher").click();
    await dee.by("person-dee").click();
    await expect(dee.by("duty")).toHaveAttribute("data-state", what === "refused" ? "off" : "on");
    if (what === "accepted") await expect(dee.by("ride")).toHaveAttribute("data-ride", ride.rideId);
  });

test("a snapshot that was on its way when `Go off duty` was pressed doesn't put the driver back on duty", async ({ meet, mock }) => {
  const dee = await meet("/trips", "dee");
  await dee.page.addInitScript(() => {
    const Real = window.Worker;
    window.Worker = class extends Real {
      last: unknown;
      constructor(url: string | URL, options?: WorkerOptions) {
        super(url, options);
        this.addEventListener("message", ({ data }) => "snapshot" in data && (this.last = data));
      }
      override postMessage(command: { do: string }) {
        super.postMessage(command);
        if (command.do === "off-duty") this.onmessage!(new MessageEvent("message", { data: this.last }));
      }
    } as typeof Worker;
  });
  await dee.page.goto(`${mock.origin}/drive`);
  await dee.onDuty(NEAR);
  const kept = () => dee.page.evaluate(() => localStorage.getItem("kerbline.duty.dee"));
  expect(await kept()).not.toBeNull();
  await dee.by("off-duty").click();
  await expect(dee.by("duty")).toHaveAttribute("data-state", "off");
  expect(await kept()).toBeNull();
  await dee.onDuty(NEAR);
  await expect.poll(kept).not.toBeNull();
});
