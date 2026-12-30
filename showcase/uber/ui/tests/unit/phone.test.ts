import assert from "node:assert/strict";
import { test } from "node:test";
import { metresBetween } from "../../src/logic/geo.ts";
import { anOffer, aRide, at, FakeWorld, HERE, problem } from "./world.ts";

/** On duty, with an offer on the screen that ends in 10 s. */
async function offered(id = "one") {
  const world = new FakeWorld();
  await world.phone.goOnDuty(HERE, true);
  await world.pass(1_500);
  world.stands.offer = anOffer(id, world.time + 10_000);
  world.pushOffer(id);
  await world.pass(0);
  assert.equal(world.last.offer?.offerId, id);
  return world;
}
const looks = (w: FakeWorld) => w.of("GET", "/api/driver");

test("going on duty: the lock, `back` only if it was pressed, the stream, the first ping at once", async () => {
  for (const pressed of [true, false]) {
    const world = new FakeWorld();
    await world.phone.goOnDuty(HERE, pressed);
    await world.pass(0);
    assert.equal(world.locked, "mine");
    assert.equal(world.of("POST", "/api/driver/back").length, pressed ? 1 : 0);
    assert.equal(world.streams.length, 1);
    assert.deepEqual(world.pings().map((p) => [p.at, p.body.seq, p.body.lat, p.body.lng]), [[0, 1, HERE.lat, HERE.lng]]);
    assert.equal(world.last.duty, "on");
  }
});

test("`back` that fails or hangs holds nothing up", async () => {
  const world = new FakeWorld();
  world.instead = ({ path }) => (path === "/api/driver/back" ? "silence" : undefined);
  await world.phone.goOnDuty(HERE, true);
  await world.pass(9_000);
  assert.equal(world.pings()[0].at, 0);
  assert.equal(world.last.failure, null);
});

test("pressed twice, it is one time on duty", async () => {
  const world = new FakeWorld();
  void world.phone.goOnDuty(HERE, true);
  void world.phone.goOnDuty(HERE, true);
  await world.pass(3_000);
  assert.equal(world.last.duty, "on");
  assert.equal(world.pings().length, 1);
  assert.equal(world.streams.length, 1);
});

test("another tab is on duty: this one says so and does nothing, until that one is gone", async () => {
  const world = new FakeWorld();
  world.locked = "theirs";
  world.stands.offer = anOffer("one", 10_000);
  world.phone.open();
  await world.phone.goOnDuty(HERE, false);
  await world.pass(30_000);
  assert.equal(world.last.duty, "elsewhere");
  assert.equal(world.pings().length + world.streams.length, 0);
  assert.equal(looks(world).length, 1);
  world.stands.offer = null;
  world.theyLetGo();
  await world.pass(0);
  assert.equal(world.last.duty, "off");
  await world.phone.goOnDuty(HERE, false);
  assert.equal(world.last.duty, "on");
});

test("the stream: 6 s without a byte, or its end, and it is opened again after 1 s; each `ready` asks how the driver stands", async () => {
  const world = new FakeWorld();
  await world.phone.goOnDuty(HERE, false);
  await world.pass(5_000);
  assert.equal(looks(world).length, 1);
  world.beats = false;
  await world.pass(6_900); // the last beat was at 4 s: given up at 10 s, open again at 11 s
  assert.deepEqual(world.streams.map((s) => [s.at, s.open]), [[0, false], [11_000, true]]);
  world.beats = true;
  world.streams[1].ended();
  // An offer that was pushed while nobody listened is found.
  world.stands.offer = anOffer("one", 20_000);
  await world.pass(1_100);
  assert.equal(world.streams.length, 3);
  assert.equal(world.last.offer?.offerId, "one");
});

test("an offer pushed twice is one card; its seconds are the server's, whatever this phone's clock says", async () => {
  const world = await offered();
  const before = world.told.length;
  world.pushOffer("one");
  await world.pass(100);
  assert.ok(world.told.slice(before).every((s) => s.offer?.offerId === "one"));
  assert.equal(world.last.offerLeftMs, 10_000);
  const count = looks(world).length;
  await world.pass(6_000);
  assert.equal(looks(world).length - count, 3, "asked every 2 s while it is on the screen");
});

test("nobody answered: the offer has ended, the driver rests, and `I'm back` ends that", async () => {
  const world = await offered();
  await world.pass(10_000);
  world.stands = { offer: null, ride: null, restingUntil: at(world.time + 120_000) };
  await world.pass(2_000);
  assert.equal(world.last.offer, null);
  assert.equal(world.last.news?.kind, "offer-gone");
  assert.equal(world.last.restLeftMs, 118_000 + (world.time - 13_500));
  world.stands.restingUntil = null;
  world.phone.back();
  await world.pass(0);
  assert.equal(world.last.restingUntil, null);
  assert.deepEqual(world.last.news, null);
});

test("accept: the answer is lost once, and it is said again; then the phone drives to the pickup at 12 m/s", async () => {
  const world = await offered();
  let tries = 0;
  world.instead = (r) => {
    if (r.method !== "PUT") return undefined;
    world.stands = { offer: null, ride: aRide("ride-of-one"), restingUntil: null };
    return tries++ ? undefined : { status: 0, json: null };
  };
  world.phone.accept();
  world.phone.accept();
  await world.pass(600);
  assert.equal(tries, 2);
  assert.equal(world.last.ride?.rideId, "ride-of-one");
  assert.equal(world.last.news, null);
  const from = world.last.place!;
  await world.pass(5_000);
  assert.ok(Math.abs(metresBetween(from, world.last.place!) - 60) < 1);
  await world.pass(60_000);
  assert.deepEqual(world.last.place, aRide("x").pickup, "and it stops there");
  world.rides.set("ride-of-one", aRide("ride-of-one"));
  world.phone.pickUp();
  await world.pass(0);
  assert.equal(world.last.ride?.status, "PICKED_UP");
  await world.pass(10_000);
  assert.ok(metresBetween(aRide("x").pickup, world.last.place!) > 100);
  world.phone.finish();
  await world.pass(0);
  assert.equal(world.last.ride, null);
  assert.match(world.told.at(-1)!.news!.text, /\$10\.46/);
  await world.pass(5_000);
  assert.equal(world.told.at(-1)!.news?.kind, "finished");
});

test("accepting too late: the reason, and no card", async () => {
  for (const code of ["offer-over", "ride-closed"]) {
    const world = await offered();
    world.instead = ({ method }) => (method === "PUT" ? problem(409, code, `Too late: ${code}`) : undefined);
    world.phone.accept();
    await world.pass(3_000);
    assert.equal(world.last.offer, null, "also while the next look still has it");
    assert.deepEqual(world.last.news, { kind: "too-late", text: `Too late: ${code}` });
  }
});

test("an acceptance isn't tried any more once its offer has ended", async () => {
  const world = await offered();
  await world.pass(9_000);
  world.instead = ({ method }) => (method === "PUT" ? problem(503, "busy") : undefined);
  world.phone.accept();
  await world.pass(20_000);
  assert.deepEqual(world.requests.filter((r) => r.method === "PUT").map((r) => r.at - 1_500), [9_000, 9_500]);
  assert.ok(world.last.failure);
});

test("a look that began before the answer to `decline` doesn't bring the card back", async () => {
  const world = await offered();
  world.delay = ({ method, path }) => (method === "GET" && path === "/api/driver" ? 500 : 0);
  const old = world.stands.offer;
  world.pushOffer("one"); // a look that takes half a second, and sees the offer
  await world.pass(100);
  world.stands.offer = null;
  world.phone.decline();
  await world.pass(0);
  assert.equal(world.last.offer, null);
  const from = world.told.length;
  world.stands.offer = old; // even a copy of ride-service that is behind
  await world.pass(3_000);
  assert.ok(world.told.slice(from).every((s) => s.offer === null && s.news === null));
});

test("a look that began before the answer to `accept` doesn't take the ride away", async () => {
  const world = await offered();
  world.delay = ({ method, path }) => (method === "GET" && path === "/api/driver" ? 500 : 0);
  world.pushOffer("one");
  await world.pass(100);
  world.instead = ({ method }) => {
    if (method === "PUT") world.stands = { offer: null, ride: aRide("ride-of-one"), restingUntil: null };
    return undefined;
  };
  world.phone.accept();
  await world.pass(0);
  const from = world.told.length;
  await world.pass(3_000);
  assert.ok(world.told.slice(from).every((s) => s.ride?.rideId === "ride-of-one"));
  assert.equal(world.of("GET", "/api/rides/ride-of-one").length, 0);
});

test("the rider cancels: the ride is gone, and the driver is told why, also if the first question fails", async () => {
  const world = await offered();
  world.stands = { offer: null, ride: aRide("ride-of-one"), restingUntil: null };
  await world.pass(2_000);
  assert.equal(world.last.ride?.rideId, "ride-of-one");
  world.stands.ride = null;
  world.rides.set("ride-of-one", { ...aRide("ride-of-one", "CANCELLED"), cancelledBy: "RIDER" });
  let failed = false;
  world.instead = ({ path }) => (path === "/api/rides/ride-of-one" && !failed ? ((failed = true), problem(503, "busy")) : undefined);
  await world.pass(4_000);
  assert.deepEqual(world.last.news, { kind: "ride-cancelled", text: "The rider has cancelled. You are free." });
  const asked = world.requests.length;
  await world.pass(4_000);
  assert.ok(world.requests.slice(asked).every((r) => r.path === "/api/driver/position"), "then it is quiet again");
});

test("ride-service is away: the last it knew stays, one lost answer isn't news, and it asks until it is back", async () => {
  const world = await offered();
  world.stands = { offer: null, ride: aRide("ride-of-one"), restingUntil: null };
  await world.pass(2_000);
  world.instead = ({ path }) => (path === "/api/driver" ? problem(503, "database-unavailable") : undefined);
  await world.pass(2_000);
  assert.equal(world.last.notAnswering, null);
  await world.pass(2_000);
  assert.match(world.last.notAnswering!, /isn't answering/);
  assert.equal(world.last.ride?.rideId, "ride-of-one");
  world.instead = () => undefined;
  await world.pass(2_000);
  assert.equal(world.last.notAnswering, null);
});

test("off duty: the offer is declined, the ping under way is waited for, three tries, and nothing is sent after that", async () => {
  const world = await offered();
  world.delay = ({ path }) => (path === "/api/driver/position" ? 1_500 : 0);
  await world.pass(100);
  world.phone.putAt({ lat: HERE.lat + 0.01, lng: HERE.lng });
  await world.pass(1_000);
  const pings = world.pings().length;
  let tries = 0;
  world.instead = ({ path }) => (path === "/api/driver/off-duty" && ++tries < 3 ? problem(503, "positions-unavailable") : undefined);
  void world.phone.goOffDuty();
  const pressed = world.time;
  await world.pass(5_000);
  assert.equal(world.requests.filter((r) => r.method === "PUT")[0].body.answer, "DECLINE");
  const off = world.of("POST", "/api/driver/off-duty");
  assert.equal(off.length, 3);
  assert.ok(off[0].at > pressed && off[0].at <= pressed + 1_500, "after the ping under way");
  assert.equal(off[0].body.session, world.pings()[0].body.session);
  assert.equal(world.last.duty, "off");
  assert.equal(world.last.failure, null);
  await world.pass(60_000);
  assert.equal(world.pings().length, pings);
});

test("off duty, and an offer still comes: declined without a card for 10 s; then the stream is closed and the lock is free", async () => {
  const world = new FakeWorld();
  await world.phone.goOnDuty(HERE, true);
  await world.pass(1_000);
  void world.phone.goOffDuty();
  await world.pass(3_000);
  const from = world.told.length;
  world.stands.offer = anOffer("late", world.time + 10_000);
  world.pushOffer("late");
  await world.pass(1_000);
  assert.deepEqual(world.requests.filter((r) => r.method === "PUT").map((r) => [r.path, r.body.answer]), [["/api/driver/offers/late", "DECLINE"]]);
  assert.ok(world.told.slice(from).every((s) => s.offer === null));
  assert.equal(world.locked, "mine", "or another tab's offers would be declined here");
  assert.equal(world.last.idle, false);
  await world.pass(7_000);
  assert.equal(world.streams[0].open, false);
  assert.equal(world.locked, "free");
  assert.equal(world.last.idle, true);
});

test("on duty again within those 10 s: another session, and offers are shown", async () => {
  const world = new FakeWorld();
  await world.phone.goOnDuty(HERE, true);
  await world.pass(1_000);
  void world.phone.goOffDuty();
  await world.pass(1_000);
  await world.phone.goOnDuty(HERE, true);
  await world.pass(15_000);
  assert.equal(new Set(world.pings().map((p) => p.body.session)).size, 2);
  assert.equal(world.pings().at(-1)!.body.seq, 1);
  world.stands.offer = anOffer("one", world.time + 10_000);
  world.pushOffer("one");
  await world.pass(0);
  assert.equal(world.last.offer?.offerId, "one");
});

test("going off duty isn't possible during a ride, and says so if nobody heard it", async () => {
  const riding = await offered();
  riding.stands = { offer: null, ride: aRide("ride-of-one"), restingUntil: null };
  await riding.pass(2_000);
  await riding.phone.goOffDuty();
  assert.equal(riding.last.duty, "on");

  const world = new FakeWorld();
  world.instead = ({ path }) => (path === "/api/driver/off-duty" ? "silence" : undefined);
  await world.phone.goOnDuty(HERE, true);
  await world.pass(1_000);
  void world.phone.goOffDuty();
  await world.pass(8_000);
  assert.equal(world.last.duty, "off");
  assert.match(world.last.failure!, /within 30 seconds/);
});
