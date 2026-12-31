import assert from "node:assert/strict";
import { test } from "node:test";
import { metresBetween } from "../../src/logic/geo.ts";
import { aRide, contract, FakeWorld, HERE, problem } from "./world.ts";

// contracts/vectors/pings.json, through the whole phone: the clock, its looks, the repeats.
const vectors = contract("vectors/pings.json");

for (const c of vectors.cases)
  for (const refusal of c.notHeard.length ? (["refused at once", "no answer at all"] as const) : (["taken"] as const))
    test(`pings: ${c.name}, ${refusal}`, async () => {
      const world = new FakeWorld();
      const away = (ms: number) => c.notHeard.some((w: { from: number; to: number }) => ms >= w.from * 1000 && ms <= w.to * 1000);
      world.instead = ({ path, at }) => (path === "/api/driver/position" && away(at) ? (refusal === "refused at once" ? problem(503, "positions-unavailable") : "silence") : undefined);
      // Due east for as long as it takes: the phone drives there as it drives to a pickup.
      world.stands.ride = { ...aRide("r"), pickup: { lat: HERE.lat, lng: HERE.lng + 0.3 } };
      world.phone.open();
      await world.pass(0);
      let [worst, longest] = [0, 0];
      let heardAt = 0;
      let heardFrom = HERE;
      world.phone.speed = 0;
      await world.phone.goOnDuty(HERE, false);
      await world.pass(0);
      for (const leg of c.legs)
        for (let s = 0; s < leg.seconds; s++) {
          world.phone.speed = leg.metresPerSecond;
          await world.pass(1000);
          const taken = world.pings().filter((p) => p.answered === 204).at(-1);
          if (taken) [heardAt, heardFrom] = [taken.at, taken.body];
          worst = Math.max(worst, metresBetween(heardFrom, world.last.place!));
          longest = Math.max(longest, (world.time - heardAt) / 1000);
        }
      const sent = world.pings();
      assert.equal(sent.length, c.pings);
      if (c.sentAt) assert.deepEqual(sent.map((p) => p.at / 1000), c.sentAt);
      assert.deepEqual(sent.map((p) => p.body.seq), sent.map((_, i) => i + 1));
      assert.equal(new Set(sent.map((p) => p.body.session)).size, 1);
      assert.ok(Math.abs(worst - c.worstMetres) < 1, `worst ${worst}`);
      assert.equal(longest, c.longestSilence);
    });

test("a phone that isn't heard for 10 s says so, until it is; a parked one that is heard never does", async () => {
  const world = new FakeWorld();
  let away = false;
  world.instead = ({ path }) => (away && path === "/api/driver/position" ? problem(503, "positions-unavailable") : undefined);
  await world.phone.goOnDuty(HERE, true);
  await world.pass(39_500);
  assert.ok(world.told.every((s) => s.duty === "on"));
  away = true;
  await world.pass(500); // the heartbeat of second 40 is refused
  await world.pass(9_900);
  assert.equal(world.last.duty, "on");
  await world.pass(1_100);
  assert.equal(world.last.duty, "not-found");
  away = false;
  await world.pass(2_000);
  assert.equal(world.last.duty, "on");
});

test("nobody has ever heard it: that counts from the first try", async () => {
  const world = new FakeWorld();
  world.instead = ({ path }) => (path === "/api/driver/position" ? "silence" : undefined);
  await world.phone.goOnDuty(HERE, true);
  await world.pass(9_900);
  assert.equal(world.last.duty, "on");
  await world.pass(200);
  assert.equal(world.last.duty, "not-found");
});

test("a refusal that won't get better takes the phone off duty, with its reason; one without a code doesn't", async () => {
  for (const [answer, duty] of [[problem(401, "not-signed-in", "Choose who you are first."), "refused"], [{ status: 403, json: null }, "on"]] as const) {
    const world = new FakeWorld();
    world.instead = ({ path }) => (path === "/api/driver/position" ? answer : undefined);
    await world.phone.goOnDuty(HERE, true);
    await world.pass(5_000);
    assert.equal(world.last.duty, duty);
    assert.equal(world.last.refusal, duty === "refused" ? "Choose who you are first." : null);
    assert.equal(world.pings().length, duty === "refused" ? 1 : 3);
    assert.equal(world.locked, duty === "refused" ? "free" : "mine");
    assert.equal(world.streams[0].open, duty !== "refused");
  }
});
