import assert from "node:assert/strict";
import { test } from "node:test";
import { later } from "../../src/logic/ride.ts";
import { anOffer, aRide, at, FakeWorld, HERE, problem } from "./world.ts";

// Answers overtake each other, get lost and come late: what a review found, and what has the same cause.

async function offered() {
  const world = new FakeWorld();
  await world.phone.goOnDuty(HERE, true);
  await world.pass(1_500);
  comes(world, "one");
  await world.pass(0);
  assert.equal(world.last.offer?.offerId, "one");
  return world;
}
function comes(world: FakeWorld, id: string) {
  world.stands.offer = anOffer(id, world.time + 10_000);
  world.pushOffer(id);
}
const puts = (w: FakeWorld) => w.requests.filter((r) => r.method === "PUT");
const matched = { offer: null, ride: aRide("ride-of-one"), restingUntil: null };

test("the answer to `decline` is lost, another offer comes, and the repeat's answer leaves that one alone", async () => {
  const world = await offered();
  world.instead = (r) => {
    if (r.method !== "PUT" || puts(world).length > 1) return undefined;
    world.stands.offer = null;
    return { status: 0, json: null };
  };
  world.phone.decline();
  await world.pass(200);
  comes(world, "two");
  await world.pass(5_000);
  assert.deepEqual(puts(world).map((r) => r.path), ["/api/driver/offers/one", "/api/driver/offers/one"]);
  assert.equal(world.last.offer?.offerId, "two");
  assert.equal(world.last.news, null);
});

test("a slow answer to `back` leaves alone the offer that was shown meanwhile", async () => {
  const world = new FakeWorld();
  world.delay = ({ path }) => (path === "/api/driver/back" ? 3_000 : 0);
  await world.phone.goOnDuty(HERE, true);
  await world.pass(2_000);
  comes(world, "one");
  await world.pass(100);
  const from = world.told.length;
  await world.pass(4_000);
  assert.ok(world.told.slice(from).every((s) => s.offer?.offerId === "one" && s.news === null));
});

test("two copies of ride-service whose clocks differ by a second: what was asked for later counts, whatever its time says", async () => {
  const world = await offered();
  world.stands.offer = null;
  world.phone.decline();
  await world.pass(0);
  world.stands.offer = anOffer("two", world.time + 10_000);
  const behind = { ...world.driverNow(), serverTime: at(world.time - 1_000) };
  world.instead = ({ method, path }) => (method === "GET" && path === "/api/driver" ? { status: 200, json: behind } : undefined);
  world.pushOffer("two");
  await world.pass(0);
  assert.equal(world.last.offer?.offerId, "two");
});

test("a no goes on being said after the offer has ended: it ends the rest", async () => {
  const world = await offered();
  await world.pass(9_800);
  world.instead = ({ method }) => {
    if (method !== "PUT") return undefined;
    if (puts(world).length < 3) return problem(503, "busy");
    world.stands = { offer: null, ride: null, restingUntil: null };
    return undefined;
  };
  world.phone.decline();
  await world.pass(300);
  world.stands = { offer: null, ride: null, restingUntil: at(world.time + 120_000) };
  await world.pass(3_000);
  assert.equal(puts(world).length, 3);
  assert.equal(world.last.restingUntil, null);
  assert.equal(world.last.failure, null);
});

test("the answer to an acceptance hangs, but a look has the ride: picked up at once, and no complaint afterwards", async () => {
  const world = await offered();
  world.rides.set("ride-of-one", aRide("ride-of-one"));
  world.instead = ({ method }) => (method === "PUT" ? ((world.stands = { ...matched }), "silence") : undefined);
  world.phone.accept();
  await world.pass(3_000);
  assert.equal(world.last.ride?.rideId, "ride-of-one");
  assert.equal(world.last.doing, null);
  world.phone.pickUp();
  await world.pass(100);
  assert.equal(world.last.ride?.status, "PICKED_UP");
  const from = world.told.length;
  await world.pass(20_000);
  assert.equal(puts(world).length, 1, "nothing is left to say again");
  assert.ok(world.told.slice(from).every((s) => s.failure === null && s.ride?.status === "PICKED_UP"));
});

test("an acceptance that hangs doesn't hold up the next offer", async () => {
  const world = await offered();
  world.instead = ({ path }) => (path.endsWith("/one") ? "silence" : undefined);
  world.phone.accept();
  await world.pass(100);
  comes(world, "two");
  await world.pass(100);
  assert.equal(world.last.doing, null);
  world.phone.decline();
  await world.pass(100);
  assert.equal(puts(world).at(-1)!.path, "/api/driver/offers/two");
});

test("off duty while an acceptance is under way: refused, it goes off duty; accepted, it is a ride and stays on", async () => {
  for (const [answer, duty] of [[problem(409, "ride-closed"), "off"], [problem(409, "driver-busy"), "off"], ["silence", "off"], [undefined, "on"]] as const) {
    const world = await offered();
    world.delay = ({ method }) => (method === "PUT" ? 1_000 : 0);
    world.instead = ({ method }) => {
      if (method !== "PUT") return undefined;
      world.stands = answer ? { offer: null, ride: null, restingUntil: null } : { ...matched };
      return answer;
    };
    world.phone.accept();
    await world.pass(100);
    void world.phone.goOffDuty();
    await world.pass(40_000);
    assert.equal(world.last.duty, duty);
    assert.equal(world.of("POST", "/api/driver/off-duty").length, duty === "off" ? 1 : 0);
    assert.equal(world.last.idle, duty === "off");
  }
});

test("a look that was read just before the acceptance was saved, and comes after its answer, doesn't take the ride away", async () => {
  const world = await offered();
  await world.pass(1_990); // the next look is about to go out
  const said = world.time + 20;
  const open = world.stands.offer;
  world.rides.set("ride-of-one", aRide("ride-of-one"));
  let overlapping = true;
  world.delay = ({ method, path }) => (method === "PUT" ? 30 : path === "/api/driver" && overlapping ? 60 : 0);
  world.instead = ({ method, path }) => {
    if (method === "PUT") {
      world.stands = { ...matched };
      return { status: 200, json: { ...world.driverNow(), serverTime: at(said) } };
    }
    if (path !== "/api/driver" || !overlapping) return undefined;
    queueMicrotask(() => (overlapping = false)); // once its delay has been asked for
    return { status: 200, json: { ...world.driverNow(), offer: open, ride: null, serverTime: at(said + 3) } };
  };
  await world.pass(10);
  world.phone.accept();
  await world.pass(1_000);
  assert.ok(!overlapping, "a look has overlapped");
  assert.equal(world.last.ride?.rideId, "ride-of-one");
  assert.equal(world.last.offer, null);
});

test("a rider's page: an old answer about the ride before never replaces the one that was asked for after it", () => {
  const before = { ...aRide("a", "MATCHING"), requestedAt: at(0), serverTime: at(9_000) };
  const now = { ...aRide("b", "MATCHING"), requestedAt: at(5_000), serverTime: at(5_000) };
  assert.equal(later(now, before), now);
  assert.equal(later(now, { ...before, status: "CANCELLED" }), now);
  assert.equal(later<typeof now>(before, now), now);
});
