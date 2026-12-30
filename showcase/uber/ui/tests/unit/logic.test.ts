import assert from "node:assert/strict";
import { test } from "node:test";
import type { RidePage, RideStatus } from "../../src/app/types.ts";
import { screenOf } from "../../src/logic/address.ts";
import { money, pingsInstead, said, secondsLeft, timeLeft } from "../../src/logic/format.ts";
import { fit, fromPixels, metresBetween, placeFrom, rounded, toPixels, towards } from "../../src/logic/geo.ts";
import { persist, type Answer } from "../../src/logic/http.ts";
import { calledSo, namedAround, whereabouts } from "../../src/logic/names.ts";
import { later } from "../../src/logic/ride.ts";
import { EventReader } from "../../src/phone/events.ts";
import { aRide, at, contract, HERE } from "./world.ts";

test("metres, as the maps and prices of the contract have them", () => {
  const { pickup, cases } = contract("vectors/prices.json");
  for (const c of cases) assert.equal(Math.floor(metresBetween(pickup, c.destination) * 1.3), c.metres);
});

test("a place as somebody types it, and nothing else", () => {
  for (const [text, place] of [["-26.2041, 28.0473", HERE], [" −26.2041 28.0473 ", HERE], ["0,0", { lat: 0, lng: 0 }], ["-26.2041,28.448121", { lat: -26.2041, lng: 28.448121 }]] as const) assert.deepEqual(placeFrom(text), place, text);
  for (const text of ["", null, "-26.2", "86, 0", "0, 181", "Kiln Row", "1, 2, 3", "1e1, 2", "NaN, 2"]) assert.equal(placeFrom(text), null, String(text));
});

test("the map: there and back, also across the date line and far north; a fit shows everything", () => {
  for (const centre of [HERE, { lat: 69.65, lng: 18.96 }, { lat: -16.8, lng: 179.99 }, { lat: 0, lng: 0 }]) {
    const view = { centre, metresPerPixel: 20 };
    for (const [x, y] of [[0, 0], [200, -150], [-333, 80]]) {
      const [bx, by] = toPixels(view, fromPixels(view, x, y));
      assert.ok(Math.hypot(bx - x, by - y) < 1e-6);
    }
    assert.ok(Math.abs(metresBetween(centre, fromPixels(view, 100, 0)) - 2000) < 5);
    const there = fromPixels(view, 300, 220);
    const fitted = fit([centre, there], 390, 280);
    for (const p of [centre, there]) assert.ok(toPixels(fitted, p).every((n, i) => Math.abs(n) <= [195, 140][i] - 40));
  }
  assert.equal(fit([HERE], 390, 280).metresPerPixel, 5);
});

test("driving towards a place never goes past it", () => {
  const goal = { lat: HERE.lat + 0.001, lng: HERE.lng };
  assert.ok(Math.abs(metresBetween(HERE, towards(HERE, goal, 12)) - 12) < 0.01);
  assert.deepEqual(towards(HERE, goal, 500), goal);
  assert.deepEqual(towards(goal, goal, 12), goal);
  assert.ok(Math.abs(towards({ lat: 0, lng: 179.999 }, { lat: 0, lng: -179.999 }, 200).lng) > 179.99);
});

test("names: the same for everybody, no two alike within 40 km, and a typed one is found", () => {
  for (const { lat, lng } of contract("vectors/regions.json").places as { lat: number; lng: number }[]) {
    const around = namedAround({ lat, lng }, 9);
    assert.equal(new Set(around.map((n) => n.name)).size, around.length);
    const [first] = around;
    assert.deepEqual(calledSo(` ${first.name.toUpperCase()} `, { lat, lng }), first.place);
    assert.equal(whereabouts(first.place), first.name);
    assert.match(whereabouts({ lat, lng }), /^([A-Z][a-z]+ [A-Z][a-z]+|[\d.]+ (m|km) (north|south|east|west|-)+ of [A-Z][a-z]+ [A-Z][a-z]+)$/);
  }
  assert.equal(calledSo("Nowhere At All", HERE), null);
  assert.equal(calledSo("", HERE), null);
});

test("a ride never goes back, whichever answer comes last", () => {
  const ride = (status: RideStatus, ms: number, rideId = "a"): RidePage => ({ ...aRide(rideId, status), serverTime: at(ms) });
  const matched = ride("MATCHED", 1000);
  assert.equal(later(matched, ride("MATCHING", 2000)), matched);
  assert.equal(later(matched, ride("MATCHED", 500)), matched);
  assert.equal(later(matched, ride("CANCELLED", 500)).status, "CANCELLED");
  assert.equal(later(matched, ride("MATCHED", 1500)).serverTime, at(1500));
  assert.equal(later(ride("COMPLETED", 9000), { ...ride("MATCHING", 9500, "b"), requestedAt: at(9400) }).rideId, "b");
});

test("asking again: after 0.5, 1 and 2 s, for no answer, 408, 429, 502, 503 and 504; any other answer is final", async () => {
  for (const status of [0, 408, 429, 502, 503, 504, 200, 201, 400, 404, 409, 500]) {
    const pauses: number[] = [];
    let tries = 0;
    const answer = await persist(async (): Promise<Answer> => (tries++, { status, json: null }), async (ms) => void pauses.push(ms));
    assert.equal(answer.status, status);
    assert.deepEqual(pauses, [0, 408, 429, 502, 503, 504].includes(status) ? [500, 1000, 2000] : [], String(status));
    assert.equal(tries, pauses.length + 1);
  }
});

test("server-sent events, wherever the stream was cut", () => {
  const stream = 'event: ready\ndata: {}\n\n: beat\n\nevent: offer\r\ndata: {"offerId":"1"}\r\n\r\n: beat\n\n';
  const all = [{ type: "ready", data: "{}" }, { type: "offer", data: '{"offerId":"1"}' }];
  for (let size = 1; size <= stream.length; size++) {
    const reader = new EventReader();
    const events = [];
    for (let i = 0; i < stream.length; i += size) events.push(...reader.read(stream.slice(i, i + size)));
    assert.deepEqual(events, all, `pieces of ${size}`);
  }
});

test("what is written on the screen", () => {
  assert.equal(money(1046), "$10.46");
  assert.equal(money(205), "$2.05");
  assert.deepEqual([9_999, 1, 0, -5].map(secondsLeft), [10, 1, 0, 0]);
  assert.deepEqual([582_000, 60_000, 42_000].map(timeLeft), ["9:42", "1:00", "42 s"]);
  assert.equal(pingsInstead(14, 298_000), "14 pings instead of 60");
  assert.equal(pingsInstead(1, 0), "1 ping instead of 1");
  assert.match(said({ key: "reserved", text: "Driver reserved until {at}", at: at(0) }), /^Driver reserved until \d\d:\d\d:\d\d$/);
  assert.deepEqual(["/", "/trips", "/drive/", "/dispatch", "/x", "/trips/1"].map(screenOf), ["ride", "trips", "drive", "dispatch", "nowhere", "nowhere"]);
  assert.deepEqual(rounded({ lat: 1.23456789, lng: 2 }), { lat: 1.234568, lng: 2 });
});
