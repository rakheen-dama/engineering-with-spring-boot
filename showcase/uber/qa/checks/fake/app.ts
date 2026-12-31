// A small Kerbline after contracts/, all in memory: so that the journeys can be tried without the app, and be shown to fail when one thing is
// broken. Not the app, and no model for it.
//   node checks/fake/app.ts <port> [what is broken, by commas]      QA_UI=<a folder with the built page, instead of the fake's own>
import { createHash, randomUUID } from "node:crypto";
import { existsSync, readFileSync, statSync } from "node:fs";
import { extname, join, normalize } from "node:path";
import { createServer, type ServerResponse } from "node:http";
import { away, metresBetween, type Area, type Place } from "../../support/geo.ts";
import { PROJECT } from "../../support/env.ts";
import { SERVICES, SETUP } from "../../support/infra.ts";

const port = Number(process.argv[2]);
const breaks = new Set((process.argv[3] ?? "").split(",").filter(Boolean));
const broken = (what: string) => breaks.has(what);

interface Fare { id: string; rider: string; pickup: Place; destination: Place; metres: number; seconds: number; cents: number }
interface Ride { id: string; fare: Fare; rider: string; status: string; driver: string | null; by: string | null; requested: number; matchBy: number; matched: number | null; pickedUp: number | null; ended: number | null }
interface Offer { id: string; ride: Ride; driver: string; offered: number; expires: number; answered: number | null; outcome: string | null }
/** What each driver is doing (contracts/rides.md, `drivers`), and where they are. */
interface Driver { offer: Offer | null; until: number | null; ride: Ride | null; place: Place | null; seen: number; ended?: string; silent?: boolean }
interface Search { asked: Set<string>; next: number; known: boolean }

const PEOPLE: Record<string, [string, string?, string?]> = {
  ada: ["Ada"], ben: ["Ben"], cas: ["Cas"], gwen: ["Gwen"], dee: ["Dee", "Blue Toyota Corolla", "KRB 104"], eli: ["Eli", "White VW Polo", "KRB 217"], finn: ["Finn", "Red Kia Rio", "KRB 388"],
};
const fares = new Map<string, Fare>();
const rides: Ride[] = [];
const offers: Offer[] = [];
const drivers = new Map<string, Driver>(["dee", "eli", "finn"].map((d) => [d, { offer: null, until: null, ride: null, place: null, seen: 0 }]));
const searches = new Map<string, Search>();
const streams = new Map<string, Set<ServerResponse>>();
const partners = { maps: true, push: true };
let concert: any = null;
let rideSeconds = 20;
let mapsFailed = false;

const down = new Set<string>();
const started = new Map(SERVICES.map((s) => [s, Date.now() - 60_000]));
const restarts = new Map<string, number>();
const copies = new Map<string, number>();
let [looks, matchingStarts] = [0, 0];
/** Some seconds after its start a service is ready. */
const up = (service: string, after = 0) => !down.has(service) && Date.now() - started.get(service)! >= after;
const shard = (name: string) => Number(createHash("md5").update(name).digest().readBigUInt64BE() % 3n);
const AREAS: Area[] = JSON.parse(readFileSync(new URL("../../../contracts/vectors/regions.json", import.meta.url), "utf8")).places;
const near = (p: Place) => AREAS.toSorted((a, b) => metresBetween(a, p) - metresBetween(b, p))[0];
const redis = (n: number) => up(`redis-${n + 1}`, broken("redis-slow") ? 25_000 : 1000);

// ── ride-service ──
class Problem extends Error {
  status: number;
  code: string;
  more: object;
  constructor(status: number, code: string, detail = "", more = {}) {
    super(detail);
    [this.status, this.code, this.more] = [status, code, more];
  }
}
const notFound = () => new Problem(404, "not-found", "There is nothing here.");
const iso = (at: number | null) => (at === null ? null : new Date(at).toISOString());
const isOpen = (o: Offer) => !o.outcome && o.expires > Date.now();
const empty = (o: Offer) => {
  const d = drivers.get(o.driver)!;
  if (d.offer === o) [d.offer, d.until] = [null, null];
};
const end = (r: Ride, status: string) => {
  [r.status, r.ended] = [status, Date.now()];
  const d = r.driver && drivers.get(r.driver);
  if (d && d.ride === r && !broken("never-free")) d.ride = null;
};
const page = (r: Ride) => ({
  rideId: r.id, status: r.status, riderName: PEOPLE[r.rider]?.[0] ?? r.rider, pickup: r.fare.pickup, destination: r.fare.destination, metres: r.fare.metres, seconds: r.fare.seconds,
  cents: r.fare.cents + (broken("other-price") && r.status === "COMPLETED" ? 100 : 0), currency: "USD",
  driver: r.driver ? { name: PEOPLE[r.driver]?.[0] ?? r.driver, car: PEOPLE[r.driver]?.[1] ?? "A car", plate: broken("wrong-plate") ? "KRB 999" : (PEOPLE[r.driver]?.[2] ?? "SIM 000") } : null,
  requestedAt: iso(r.requested), matchBy: iso(r.matchBy), matchedAt: iso(r.matched), pickedUpAt: iso(r.pickedUp), endedAt: iso(r.ended), cancelledBy: r.by,
  asked: offers.filter((o) => o.ride === r && o.outcome !== "WITHDRAWN").length, serverTime: iso(Date.now()), facts: [],
});
const REST = 120_000;
const now = (id: string) => {
  const d = drivers.get(id)!;
  const o = d.offer && isOpen(d.offer) ? d.offer : null;
  const rests = d.until !== null && d.until <= Date.now() && d.until + REST > Date.now();
  return {
    offer: o && { offerId: o.id, rideId: o.ride.id, riderName: PEOPLE[o.ride.rider][0], pickup: o.ride.fare.pickup, metres: o.ride.fare.metres, seconds: o.ride.fare.seconds, cents: o.ride.fare.cents, currency: "USD", expiresAt: iso(o.expires) },
    ride: d.ride && page(d.ride), restingUntil: rests ? iso(d.until! + REST) : null, serverTime: iso(Date.now()), facts: [],
  };
};
const underWay = (r: Ride) => ["MATCHING", "MATCHED", "PICKED_UP"].includes(r.status);

function request(who: string, fare: Fare): [number, any] {
  const there = rides.find((r) => r.fare === fare);
  if (there && !broken("doubles-ride")) return [200, page(there)];
  const active = rides.find((r) => r.rider === who && underWay(r));
  if (active && !broken("doubles-ride") && !broken("two-rides")) throw new Problem(409, "ride-active", "You already have a ride.", { rideId: active.id });
  return create(who, fare);
}
function create(who: string, fare: Fare): [number, any] {
  const at = Date.now();
  const ride: Ride = { id: randomUUID(), fare, rider: who, status: "MATCHING", driver: null, by: null, requested: at, matchBy: at + 60_000, matched: null, pickedUp: null, ended: null };
  rides.push(ride);
  searches.set(ride.id, { asked: new Set(), next: at + (broken("slow-offer") ? 7000 : broken("row-late") ? 5000 : 1200), known: false });
  return [201, page(ride)];
}

function accept(o: Offer, who: string) {
  const [r, d] = [o.ride, drivers.get(who)!];
  if (o.outcome === "ACCEPTED") return;
  if (r.status !== "MATCHING") throw new Problem(409, "ride-closed", "Too late: this ride isn't looking for a driver any more.");
  if (!isOpen(o) && !broken("late-yes")) throw new Problem(409, "offer-over", "Too late: this offer has ended.");
  if (d.ride) throw new Problem(409, "driver-busy", "This driver can't take a ride right now.");
  [o.outcome, o.answered] = ["ACCEPTED", Date.now()];
  [d.offer, d.until, d.ride] = [null, null, broken("driver-two-rides") && /^sim-/.test(who) ? null : r];
  [r.status, r.driver, r.matched] = ["MATCHED", who, Date.now()];
}

function step(r: Ride, who: string, what: string, body: any) {
  if (who !== r.rider && who !== r.driver) {
    if (broken("stranger-changes") && what === "complete") r.pickedUp = Date.now();
    throw notFound();
  }
  const changed = () => new Problem(409, "ride-changed", "This ride has moved on.", { rideStatus: r.status });
  if (what === "cancel") {
    if (r.status === "CANCELLED") return;
    if (broken("both-win") && r.status === "MATCHED" && body.while === "MATCHING") return end(r, "CANCELLED");
    if (r.status !== body.while) throw changed();
    for (const o of offers.filter((o) => o.ride === r && isOpen(o))) {
      if (broken("rests-withdrawn")) drivers.get(o.driver)!.until = Date.now();
      else empty(o);
      [o.outcome, o.answered] = ["WITHDRAWN", broken("no-end") ? null : Date.now()];
    }
    r.by = who === r.rider ? "RIDER" : "DRIVER";
    return end(r, "CANCELLED");
  }
  if (who !== r.driver) throw notFound();
  if (broken("pickup-needs-redis") && ![0, 1, 2].every(redis)) throw new Problem(503, "positions-unavailable");
  if (broken("rides-need-maps") && !partners.maps) throw new Problem(503, "price-unavailable");
  const [from, to] = what === "pickup" ? ["MATCHED", "PICKED_UP"] : ["PICKED_UP", "COMPLETED"];
  if (r.status === to) return;
  if (r.status !== from) throw changed();
  if (what === "pickup") [r.status, r.pickedUp] = [to, Date.now()];
  else end(r, to);
}

setInterval(() => {
  if (!up("postgres", 1500) || !up("ride-service") || broken("never-closes")) return;
  for (const r of rides) if (r.status === "MATCHING" && r.matchBy <= Date.now() && !(broken("one-unsettled") && r.rider === "fan-0")) end(r, "NO_DRIVERS");
}, 200).unref();

// ── matching-service: every search looks for its nearest driver ──
const asksTwo = (s: Search) => (broken("two-at-once") || (broken("concert-two-offers") && s.asked.size < 2));
setInterval(() => {
  const deaf = broken("deaf") && matchingStarts >= 2; // healthy, and hears nothing new
  const works = !deaf && up("matching-service", 3000) && up("temporal", 1500) && up("ride-service") && up("postgres", 1500);
  for (const [id, s] of searches) {
    const r = rides.find((r) => r.id === id)!;
    s.known ||= up("kafka", 1500) && up("matching-service") && (!broken("long-session") || Date.now() - started.get("matching-service")! > 42_000);
    if (!works || !s.known || Date.now() < s.next) continue;
    const reborn = Math.max(started.get("matching-service")!, started.get("temporal")!) > r.requested;
    if (r.status !== "MATCHING" && !(broken("old-ride") && r.status === "NO_DRIVERS" && reborn)) {
      searches.delete(id);
      continue;
    }
    if (broken("search-lost") && reborn) continue;
    if (broken("asks-again") && reborn && !s.asked.has("again")) s.asked = new Set(["again"]);
    if (offers.some((o) => o.ride === r && isOpen(o)) && !asksTwo(s)) continue;
    const left = r.status === "MATCHING" ? r.matchBy - Date.now() : 10_000;
    if (left < 5000) continue;
    s.next = Date.now() + 500;
    // A search that begins at 3 km asks these regions; if one of their servers doesn't answer, it can't say.
    if (!near(r.fare.pickup).asked3km.every((a) => redis(a.shard))) continue;
    const free = [...drivers].flatMap(([id, d]) => {
      const resting = d.until !== null && d.until + ((broken("no-rest") || broken("asks-again")) && d.until <= Date.now() ? 0 : REST) > Date.now();
      const last = broken("rest-is-last") && resting && d.until! <= Date.now(); // asked, but after everybody else
      const busy = (d.ride !== null || (resting && !last)) && !(broken("driver-two-offers") && /^sim-[45]\d$/.test(id) && d.until! > Date.now());
      if (!d.place || Date.now() - d.seen > 30_000 || busy || s.asked.has(id)) return [];
      return [{ id, d, last, metres: metresBetween(d.place, r.fare.pickup) }];
    }).filter((f) => f.metres <= 10_000).sort((a, b) => Number(a.last) - Number(b.last) || a.metres - b.metres);
    const chosen = broken("other-order") ? free.at(-1) : free[0];
    if (!chosen || (broken("few") && /fan-\d*[05]$/.test(r.rider)) || (broken("one-unsettled") && r.rider === "fan-0")) {
      s.next = Date.now() + 1000;
      continue;
    }
    const at = Date.now();
    const o: Offer = { id: randomUUID(), ride: r, driver: chosen.id, offered: at, expires: at + Math.min(10_000, left), answered: null, outcome: null };
    offers.push(o);
    if (!broken("driver-two-offers") || !chosen.d.offer) [chosen.d.offer, chosen.d.until] = [o, o.expires];
    if (partners.push) {
      s.asked.add(chosen.id);
      for (const stream of streams.get(chosen.id) ?? []) stream.write(`event: offer\ndata: ${JSON.stringify({ offerId: o.id, expiresAt: iso(o.expires) })}\n\n`);
      if (/^sim-/.test(chosen.id) && !chosen.d.silent) setTimeout(() => simulated(o), 800);
    } else {
      s.next = Date.now() + (broken("push-slow") ? 25_000 : 1000);
      setTimeout(() => {
        if (broken("push-rests")) {
          [o.expires, chosen.d.until, s.next] = [Date.now(), Date.now(), Date.now() + 2500];
          return void setTimeout(() => empty(o), 2000);
        }
        [o.outcome, o.answered] = ["WITHDRAWN", Date.now()];
        empty(o);
      }, 100);
    }
  }
}, 100).unref();

// ── The city ──
function simulated(o: Offer) {
  try {
    accept(o, o.driver);
  } catch {
    return;
  }
  setTimeout(() => step(o.ride, o.driver, "pickup", {}), rideSeconds * 500);
  setTimeout(() => {
    step(o.ride, o.driver, "complete", {});
  }, rideSeconds * 1000);
}
const sims = () => [...drivers].filter(([id]) => id.startsWith("sim-"));
setInterval(() => {
  for (const [, d] of sims()) if (d.place) d.seen = Date.now();
  if (!concert || concert.settledAt) return;
  const mine = rides.filter((r) => r.rider.startsWith("fan-") && r.requested >= concert.from);
  concert.matched = mine.filter((r) => r.matched).length;
  concert.nobody = mine.filter((r) => r.status === "NO_DRIVERS").length;
  if (concert.matched + concert.nobody === concert.riders) concert.settledAt = iso(Date.now() + (broken("settled-late") ? 66_000 : 0));
}, 200).unref();
const city = () => ({
  ready: true, partners, concert,
  drivers: { onDuty: sims().filter(([, d]) => d.place).length, silent: sims().filter(([, d]) => d.place && d.silent).length, onRide: sims().filter(([, d]) => d.ride).length },
});

// ── The API ──
const health = () => {
  const is = (ok: boolean) => (ok ? "UP" : "DOWN");
  const services = {
    gateway: "UP", "ride-service": is(up("ride-service", 2000) && up("postgres", 1500)), "location-service": is(up("location-service", 2000) && [0, 1, 2].every(redis)),
    "matching-service": is(up("matching-service", 3000) && up("temporal", 1500)), city: is(up("city", 1000)),
  };
  return { status: Object.values(services).includes("DOWN") ? "DEGRADED" : "UP", services };
};

async function api(method: string, url: URL, who: string, body: any): Promise<[number, any?]> {
  const path = url.pathname;
  const [, , area, id, what] = path.split("/");
  if (path === "/api/meta") return [200, { app: "uber", name: "Kerbline (fake)", demo: true }];
  if (path === "/api/system/health") return [200, health()];
  if (path === "/api/city/people") return [200, { items: ["ada", "ben", "cas", "dee", "eli", "finn", "gwen"].map((id) => ({ id, name: PEOPLE[id][0], role: id === "gwen" ? "DISPATCHER" : PEOPLE[id][1] ? "DRIVER" : "RIDER", car: PEOPLE[id][1] ?? null, plate: PEOPLE[id][2] ?? null })) }];
  if (!who) throw new Problem(401, "not-signed-in");
  if (["dispatch", "city"].includes(area) && who !== "gwen") throw new Problem(403, "dispatchers-only");
  if (area === "city") {
    if (id === "partners") partners[what as "maps" | "push"] = body.answering;
    if (id === "drivers" && method === "DELETE") for (const [, d] of sims()) d.place = null;
    if (id === "drivers" && method === "POST") {
      rideSeconds = body.rideSeconds ?? 20;
      for (let i = 0; i < body.count; i++) {
        PEOPLE[`sim-${i}`] = [`Sim ${i}`, "A car", "SIM 000"];
        drivers.set(`sim-${i}`, { offer: null, until: null, ride: null, place: away(body.around, Math.random() * body.radiusMetres, Math.random() * 360), seen: Date.now(), silent: i < Math.floor((body.count * (body.silentPercent ?? 0)) / 100) });
      }
    }
    if (id === "concert") {
      const from = Date.now();
      concert = { riders: body.riders, requested: body.riders, matched: 0, nobody: 0, failed: 0, startedAt: iso(from), settledAt: null, from };
      for (let i = 0; i < body.riders; i++) {
        PEOPLE[`fan-${i}`] = [`Fan ${i}`];
        const requests = () => request(`fan-${i}`, { id: randomUUID(), rider: `fan-${i}`, pickup: away(body.at, Math.random() * 300, Math.random() * 360), destination: away(body.at, 5000), metres: 6500, seconds: 783, cents: 1046 });
        if (broken("trickle")) setTimeout(requests, i * 60);
        else requests();
      }
    }
    return [id === "concert" ? 202 : 200, city()];
  }
  if (path === "/api/driver/position") {
    const d = drivers.get(who)!;
    if (broken("hides-outage") && !redis(2)) return [204];
    if (!up("location-service", 2000) || !redis(near(body).shard) || !redis(shard(who))) throw new Problem(503, "positions-unavailable", "We can't say where drivers are right now.");
    if (d.ended !== body.session) [d.place, d.seen] = [{ lat: body.lat, lng: body.lng }, Date.now()];
    return [204];
  }
  if (path === "/api/driver/off-duty") {
    Object.assign(drivers.get(who)!, { place: null, ended: body.session });
    return [204];
  }
  if (path === "/api/dispatch/drivers") {
    const at = { lat: Number(url.searchParams.get("lat")), lng: Number(url.searchParams.get("lng")) };
    if (!near(at).asked10km.every((a) => redis(a.shard))) throw new Problem(503, "positions-unavailable");
    const free = [...drivers].filter(([, d]) => d.place && !d.ride && Date.now() - d.seen <= 30_000 && metresBetween(d.place, at) <= Number(url.searchParams.get("radiusMetres")));
    return [200, { drivers: free.map(([driverId, d]) => ({ driverId, position: { ...d.place, seenAt: iso(d.seen) } })), regions: [], serverTime: iso(Date.now()), facts: [] }];
  }

  // From here on ride-service.
  if (!up("ride-service", 2000)) throw new Problem(502, "upstream-unavailable");
  if (!up("postgres", 1500)) throw new Problem(broken("says-500") ? 500 : 503, "database-unavailable", "The database isn't answering. Try again shortly.");
  if (path === "/api/fares") {
    mapsFailed ||= !partners.maps;
    if ((!partners.maps && !broken("price-anyway")) || (broken("maps-remembered") && mapsFailed)) throw new Problem(503, "price-unavailable", "We can't price this right now.");
    const metres = Math.trunc(metresBetween(body.pickup, body.destination) * 1.3);
    const seconds = Math.trunc(metres / 8.3);
    const fare = { id: randomUUID(), rider: who, ...body, metres, seconds, cents: 200 + Math.trunc((metres * 90) / 1000) + Math.trunc((seconds * 20) / 60) } as Fare;
    fares.set(fare.id, fare);
    return [201, { ...fare, fareId: fare.id, currency: "USD", serverTime: iso(Date.now()), expiresAt: iso(Date.now() + 600_000) }];
  }
  if (path === "/api/dispatch/rides") return [200, { items: rides.slice(-50).reverse().map((r) => ({ ride: page(r), offers: [] })), serverTime: iso(Date.now()) }];
  if (path === "/api/rides" && method === "POST") {
    const fare = fares.get(body.fareId);
    if (broken("needs-kafka") && !up("kafka")) throw new Problem(503, "busy");
    if (!fare || fare.rider !== who) throw notFound();
    if (broken("race-doubles")) {
      const there = rides.some((r) => r.fare === fare);
      await new Promise((r) => setTimeout(r, 20));
      if (!there) return create(who, fare); // the check has let everybody through
    }
    return request(who, fare);
  }
  if (path === "/api/rides") return [200, { items: rides.filter((r) => !underWay(r) && (r.rider === who || r.driver === who)).reverse().map(page), nextCursor: null }];
  if (path === "/api/rides/current") {
    const ride = rides.find((r) => r.rider === who && underWay(r));
    return [200, { ride: ride && !broken("forgets-ride") ? page(ride) : null, serverTime: iso(Date.now()) }];
  }
  if (area === "rides") {
    const r = rides.find((r) => r.id === id);
    if (!r || (who !== r.rider && who !== r.driver && !broken("stranger-reads"))) {
      if (r && method === "POST") step(r, who, what, body);
      throw notFound();
    }
    if (what === "car") {
      if (r.status !== "MATCHED" && r.status !== "PICKED_UP") throw notFound();
      if (![0, 1, 2].every(redis) || !up("location-service", 2000)) throw new Problem(503, "car-unavailable", "We don't know where the car is right now.");
      const d = drivers.get(r.driver!)!;
      return [200, { position: d.place && { ...d.place, seenAt: iso(d.seen) }, serverTime: iso(Date.now()) }];
    }
    if (method === "POST") step(r, who, what, body);
    return [200, page(r)];
  }
  if (area === "driver") {
    const d = drivers.get(who);
    if (!d) throw new Problem(403, "drivers-only");
    if (id === "back" && d.until !== null && d.until <= Date.now() && !broken("back-does-nothing")) [d.offer, d.until] = [null, null];
    if (id === "offers") {
      const o = offers.find((o) => o.id === what && o.driver === who);
      if (!o) throw notFound();
      if (body.answer === "ACCEPT")
        try {
          accept(o, who);
        } finally {
          empty(o);
        }
      else if (!o.outcome) {
        [o.outcome, o.answered] = ["DECLINED", Date.now()];
        empty(o);
        const s = searches.get(o.ride.id);
        if (s) s.next = Date.now() + (broken("slow-search") ? 22_000 : 500);
      }
    }
    return [200, now(who)];
  }
  throw notFound();
}

// ── What docker would be asked ──
function docker(args: string[], input: string): string {
  const [verb] = args;
  const name = (container: string) => container.slice(PROJECT.length + 1).replace(/-\d$/, (n) => (/^redis-\d$/.test(container.slice(PROJECT.length + 1)) ? n : ""));
  const stopAll = () => SERVICES.filter((s) => s !== "gateway").forEach((s) => stop(s));
  const stop = (s: string) => {
    down.add(s);
    if (s.startsWith("redis-")) for (const [id, d] of drivers) if (d.place && (near(d.place).shard === Number(s.slice(-1)) - 1 || shard(id) === Number(s.slice(-1)) - 1)) d.seen = 0;
  };
  const start = (s: string) => {
    down.delete(s);
    started.set(s, Date.now());
    if (s === "matching-service") matchingStarts++;
  };
  if (verb === "run.sh") {
    if (args[1] === "down") stopAll();
    else SERVICES.filter((s) => s !== "gateway").forEach(start);
    return "";
  }
  if (verb === "compose" && args.includes("run")) return "";
  if (verb === "compose") {
    const [service, n] = args[args.indexOf("--scale") + 1].split("=");
    copies.set(service, Number(n));
    return "";
  }
  if (verb === "ps") {
    if (!args.includes(`label=com.docker.compose.project=${PROJECT}`)) return "";
    return [...SERVICES, ...SETUP].flatMap((s) => Array.from({ length: copies.get(s) ?? 1 }, (_, i) => `${PROJECT}-${s}-${i + 1}`)).join("\n");
  }
  if (verb === "inspect" && args.join(" ").includes("RestartCount")) {
    looks++;
    return args.slice(3).map((c) => {
      const s = name(c);
      if (SETUP.includes(s)) return `/${c}\texited\t\t0\ta\t0`;
      const health = !/postgres|kafka|redis|temporal/.test(s) ? "" : broken("kafka-unhealthy") && looks > 1 && s === "kafka" ? "unhealthy" : "healthy";
      const crashed = broken("crashes-quietly") && s === "matching-service" && rides.length ? 1 : 0;
      return `/${c}\t${down.has(s) ? "exited" : "running"}\t${health}\t${crashed}\t${started.get(s)! + crashed}\t${down.has(s) ? 137 : 0}`;
    }).join("\n");
  }
  if (verb === "logs") return "";
  if (/-(gateway|\w+-service)-2$/.test(args.at(-1)!) && !args.join(" ").includes("RestartCount")) return "true"; // a second copy: there is only one of anything here
  if (args.includes("wget")) {
    const asked = new URL(args.at(-1)!);
    if (asked.pathname.includes("/actuator/")) return asked.pathname.endsWith("prometheus") ? 'http_server_requests_seconds_count{} 500\nhttp_client_requests_seconds_count{} 500' : '{"status":"UP"}';
    if (asked.pathname === "/api/system/health") return JSON.stringify(health());
    return JSON.stringify(request("ada", fares.get(JSON.parse(args[args.indexOf("--post-data") + 1]).fareId)!)[1]);
  }
  if (verb === "inspect") return String(!down.has(name(args.at(-1)!)));
  if (verb === "kill" || verb === "stop") return stop(name(args.at(-1)!)), "";
  if (verb === "start") return start(name(args.at(-1)!)), "";
  if (down.has("postgres")) throw new Error("container is not running");
  const given = Object.fromEntries(args.flatMap((a, i) => (args[i - 1] === "-v" ? [[a.split("=")[0], a.slice(a.indexOf("=") + 1)]] : [])));
  const label = /\/\* ([\w-]+) \*\//.exec(input)![1];
  const ms = (at: number | null) => (at === null ? "" : at.toFixed(3));
  const rows = (() => {
    if (label === "now") return [[ms(Date.now())]];
    if (label === "offers") return offers.filter((o) => o.offered >= Number(given.since) && (!broken("row-late") || o.offered < Date.now() - 1300)).map((o) => [o.id, o.ride.id, o.driver, ms(o.offered), ms(o.expires), ms(o.answered), o.outcome ?? ""]);
    if (label === "rides") return rides.filter((r) => r.requested >= Number(given.since)).map((r) => [r.id, r.fare.id, r.rider, r.status, r.driver ?? "", ms(r.requested), ms(r.matchBy), ms(r.matched), ms(r.ended)]);
    if (label === "ride-row") return rides.filter((r) => r.id === given.ride).map((r) => [JSON.stringify(r)]);
    if (label === "rests") return [[drivers.get(given.driver)!.until !== null && drivers.get(given.driver)!.until! <= Date.now() ? "1" : "0"]];
    throw new Error(`no answer to ${label}`);
  })();
  return rows.map((r) => r.join("\t")).join("\n") + "\n";
}

const TYPES: Record<string, string> = { ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml", ".woff2": "font/woff2" };
/** A file of the built page; any other address is the page. */
function built(folder: string, path: string): [string, Buffer] {
  const file = join(folder, normalize(path));
  if (path !== "/" && existsSync(file) && statSync(file).isFile()) return [TYPES[extname(file)] ?? "application/octet-stream", readFileSync(file)];
  return ["text/html", readFileSync(join(folder, "index.html"))];
}
const file = (name: string) => readFileSync(`${import.meta.dirname}/${name}`, "utf8");
createServer((request, response) => {
  const url = new URL(request.url!, `http://localhost:${port}`);
  const answer = (status: number, type: string, text?: string | Buffer) => void response.writeHead(status, { "Content-Type": type, "Cache-Control": "no-cache" }).end(text);
  const parts: Buffer[] = [];
  request.on("data", (d) => parts.push(d)).on("end", async () => {
    const body = Buffer.concat(parts).toString();
    if (url.pathname === "/__docker") {
      try {
        const { args, input } = JSON.parse(body);
        return answer(200, "application/json", JSON.stringify({ out: docker(args, input) }));
      } catch (e) {
        return answer(200, "application/json", JSON.stringify({ error: String(e) }));
      }
    }
    const forged = broken("forged-header") && request.headers["x-user-id"];
    const who = String(forged || (request.headers["x-acting-as"] ?? ""));
    if (process.env.QA_UI && !url.pathname.startsWith("/api")) return answer(200, ...built(process.env.QA_UI, url.pathname));
    if (url.pathname === "/phone.js") return answer(200, "text/javascript", file("phone.js"));
    if (!url.pathname.startsWith("/api")) return answer(200, "text/html", file("page.html").replace("[/*breaks*/]", JSON.stringify([...breaks])));
    if (url.pathname === "/api/driver/push") {
      if (!up("city", 1000)) return answer(502, "application/problem+json", JSON.stringify({ status: 502, code: "upstream-unavailable" }));
      response.writeHead(200, { "Content-Type": "text/event-stream" }).write("event: ready\ndata: {}\n\n");
      const mine = streams.get(who) ?? new Set();
      streams.set(who, mine.add(response));
      const beat = setInterval(() => response.write(": beat\n\n"), 2000);
      return void response.on("close", () => (clearInterval(beat), mine.delete(response)));
    }
    try {
      const [status, result] = await api(request.method!, url, who, body ? JSON.parse(body) : null);
      if (broken("slow-answer") && request.method === "POST" && url.pathname === "/api/rides") await new Promise((r) => setTimeout(r, 7200));
      return answer(status, "application/json", result === undefined ? undefined : JSON.stringify(result));
    } catch (e) {
      if (!(e instanceof Problem)) console.error(e);
      const p = e instanceof Problem ? e : new Problem(500, "unexpected");
      return answer(p.status, "application/problem+json", JSON.stringify({ status: p.status, code: p.code, detail: p.message, ...p.more }));
    }
  });
}).listen(port, "127.0.0.1", () => console.log(`fake Kerbline on ${port}${breaks.size ? `, broken: ${[...breaks].join(", ")}` : ""}`));
