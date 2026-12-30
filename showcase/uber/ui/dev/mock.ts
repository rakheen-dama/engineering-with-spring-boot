// Kerbline without Kerbline: the gateway's page and API, in memory. For building the page and its browser tests; nothing in
// src/ imports this, so it is never in the bundle. Follows ../contracts; contract.ts checks every request and answer.
import { createHash, randomUUID } from "node:crypto";
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import path from "node:path";
import type { City, Fact, Person, Ride, RideStatus, SearchOffer } from "../src/app/types.ts";
import { metresBetween, type Place } from "../src/logic/geo.ts";
import { operation } from "./contract.ts";

const DIST = path.resolve(import.meta.dirname, "../dist");
/** The built page, read once: a build that runs meanwhile (the gateway's does) empties the folder. */
const built = new Map<string, Buffer>(existsSync(DIST) ? (readdirSync(DIST, { recursive: true }) as string[]).filter((f) => statSync(path.join(DIST, f)).isFile()).map((f) => [f.replaceAll(path.sep, "/"), readFileSync(path.join(DIST, f))]) : []);
const iso = (ms: number) => new Date(Math.round(ms)).toISOString();
const fact = (key: string, text: string, at?: number): Fact => ({ key, text, ...(at ? { at: iso(at) } : {}) });
const person = (id: string, name: string, role: Person["role"], car: string | null = null, plate: string | null = null): Person => ({ id, name, role, car, plate });
export const PEOPLE = [
  person("ada", "Ada", "RIDER"), person("ben", "Ben", "RIDER"), person("cas", "Cas", "RIDER"),
  person("dee", "Dee", "DRIVER", "Blue Toyota Corolla", "KRB 104"), person("eli", "Eli", "DRIVER", "White VW Polo", "KRB 217"), person("finn", "Finn", "DRIVER", "Red Kia Rio", "KRB 388"),
  person("gwen", "Gwen", "DISPATCHER"),
];
const TEXTS: Record<string, string> = {
  "invalid-request": "Something in the request is not right.", "not-signed-in": "Choose who you are first.", "person-unknown": "Nobody has this name here yet.", "riders-only": "Only riders can do this.", "drivers-only": "Only drivers can do this.",
  "dispatchers-only": "Only the dispatcher can see this.", "not-found": "There is nothing here.", "fare-expired": "This price has run out. Ask for a new one.", "ride-active": "You already have a ride.", "ride-changed": "This ride has moved on.",
  "offer-over": "Too late: this offer has ended.", "ride-closed": "Too late: this ride isn't looking for a driver any more.", "driver-busy": "This driver can't take a ride right now.", "concert-running": "The last concert's riders aren't settled yet.",
  unexpected: "Something went wrong on our side.", "upstream-unavailable": "A part of Kerbline can't be reached.", busy: "Too much at once. Try again shortly.", "database-unavailable": "The database isn't answering. Try again shortly.",
  "price-unavailable": "We can't price this right now.", "car-unavailable": "We don't know where the car is right now.", "positions-unavailable": "We can't say where drivers are right now.",
};

class Refused extends Error {
  readonly status: number;
  readonly code: string;
  readonly more: object;
  constructor(status: number, code: string, more: object = {}) {
    super(TEXTS[code] ?? code);
    this.status = status;
    this.code = code;
    this.more = more;
  }
}

interface OfferRow extends Omit<SearchOffer, "outcome"> { rideId: string; said: "ACCEPTED" | "DECLINED" | "WITHDRAWN" | null }
interface DriverRow { offer: string | null; until: number; ride: string | null }
interface Seen { session: string; seq: number; place: Place; at: number }
export interface ApiCall { method: string; path: string; query: string; status: number; as: string | null; body: any; at: number }
type Asked = Pick<ApiCall, "method" | "path" | "as" | "body">;
type Instead = { status: number; code: string; more?: object } | "lost" | "silence" | undefined;

const OVER: RideStatus[] = ["COMPLETED", "CANCELLED", "NO_DRIVERS"];
const REGIONS = [["85bcc353fffffff", 1, 0, 0], ["85bcc3cffffffff", 0, -0.02, -0.17], ["85bcc357fffffff", 1, 0.15, 0.02], ["85bcc3cbfffffff", 0, -0.13, 0.1]] as const;

export class Mock {
  people = [...PEOPLE];
  demo = true;
  // contracts/rides.md, but shorter where a test wants it.
  times = { fareMs: 600_000, matchMs: 60_000, offerMs: 10_000, restMs: 120_000, sayDriversAfterMs: 30_000 };
  fares = new Map<string, { rider: string; pickup: Place; destination: Place; metres: number; seconds: number; cents: number; expiresAt: number; rideId?: string }>();
  rides = new Map<string, Ride & { rider: string; driverId: string | null }>();
  offers: OfferRow[] = [];
  drivers = new Map<string, DriverRow>();
  seen = new Map<string, Seen>();
  ended = new Set<string>();
  streams = new Map<string, Set<ServerResponse>>();
  /** Drivers of the city, on the map and in its figures. */
  sims: { id: string; place: Place }[] = [];
  city: City = { ready: true, drivers: { onDuty: 0, silent: 0, onRide: 0 }, concert: null, partners: { maps: true, push: true } };
  /** Searches ask by themselves, the nearest first. Off: a test makes the offers. */
  matching = true;
  /** What is away. Change it while it runs. */
  down = { ride: false, location: false, city: false };
  /** An answer instead of the mock's; "lost": it was done, and the connection breaks; "silence": nobody answers. */
  instead: ((asked: Asked) => Instead) | null = null;
  /** A call waits here after it was done, before it is answered. */
  hold: ((asked: Asked) => Promise<void> | undefined) | null = null;

  calls: ApiCall[] = [];
  /** Whatever didn't keep to the contract. The tests want this empty. */
  violations: string[] = [];
  origin = "";
  private server: Server | null = null;
  private clock: ReturnType<typeof setInterval>[] = [];

  async start(port = 0) {
    this.server = createServer((req, res) => void this.answer(req, res).catch((e) => {
      this.violations.push(String(e?.stack ?? e));
      res.destroy();
    }));
    await new Promise<void>((resolve, reject) => this.server!.once("error", reject).listen(port, "127.0.0.1", resolve));
    this.origin = `http://localhost:${(this.server.address() as AddressInfo).port}`;
    this.clock = [setInterval(() => this.tick(), 100), setInterval(() => this.eachStream((s) => s.write(": beat\n\n")), 2000)];
    return this;
  }

  async stop() {
    this.clock.forEach(clearInterval);
    this.server?.closeAllConnections();
    await new Promise((r) => this.server?.close(r));
  }

  // ── For the tests ──

  of = (method: string, path: string | RegExp, as?: string) => this.calls.filter((c) => c.method === method && (typeof path === "string" ? c.path === path : path.test(c.path)) && (!as || c.as === as));
  pings = (driver: string) => this.of("POST", "/api/driver/position", driver);
  current = (rider: string) => [...this.rides.values()].find((r) => r.rider === rider && !OVER.includes(r.status)) ?? null;
  last = () => [...this.rides.values()].at(-1)!;
  private eachStream = (use: (s: ServerResponse) => void) => this.streams.forEach((all) => all.forEach(use));
  /** Every open stream breaks off. */
  cut = () => this.eachStream((s) => s.destroy());

  /** A ride that was asked for some time ago. */
  past(rider: string, driver: string | null, minutesAgo: number, status: RideStatus, pickup: Place, destination: Place, cancelledBy: Ride["cancelledBy"] = null) {
    const at = Date.now() - minutesAgo * 60_000;
    const over = OVER.includes(status);
    const ride = this.newRide(rider, { pickup, destination, ...trip(pickup, destination) }, at);
    Object.assign(ride, { status, driverId: driver, driver: driver && this.car(driver), matchedAt: driver ? iso(at + 5000) : null, pickedUpAt: ["COMPLETED", "PICKED_UP"].includes(status) ? iso(at + 90_000) : null, endedAt: over ? iso(at + 600_000) : null, cancelledBy, asked: driver ? 1 : 0 });
    if (driver && !over) this.driverRow(driver).ride = ride.rideId;
    return ride;
  }

  offer(rideId: string, driverId: string, { push = true } = {}) {
    const ride = this.rides.get(rideId)!;
    const row = this.driverRow(driverId);
    const now = Date.now();
    const offerId = randomUUID();
    const until = Math.min(now + this.times.offerMs, Date.parse(ride.matchBy));
    const place = this.seen.get(driverId)?.place;
    this.offers.push({ offerId, rideId, driverId, driverName: this.name(driverId), offeredAt: iso(now), expiresAt: iso(until), answeredAt: null, said: null, metres: place ? Math.round(metresBetween(place, ride.pickup)) : null, region: REGIONS[0][0] });
    Object.assign(row, { offer: offerId, until });
    if (push) this.push(driverId, offerId, until);
    return offerId;
  }

  push(driverId: string, offerId: string, until: number) {
    this.streams.get(driverId)?.forEach((s) => s.write(`event: offer\ndata: ${JSON.stringify({ offerId, expiresAt: iso(until) })}\n\n`));
  }

  // ── The services ──

  private tick() {
    const now = Date.now();
    for (const ride of this.rides.values()) {
      if (ride.status !== "MATCHING") continue;
      if (Date.parse(ride.matchBy) <= now) {
        Object.assign(ride, { status: "NO_DRIVERS", endedAt: iso(now) });
        continue;
      }
      const asked = this.offers.filter((o) => o.rideId === ride.rideId);
      if (!this.matching || asked.some((o) => this.outcome(o) === "OPEN") || Date.parse(ride.matchBy) - now < Math.min(5000, this.times.offerMs)) continue;
      const [next] = [...this.seen].filter(([id, s]) => s.at > now - this.times.sayDriversAfterMs && !asked.some((o) => o.driverId === id) && this.free(id)).sort(([, a], [, b]) => metresBetween(a.place, ride.pickup) - metresBetween(b.place, ride.pickup));
      if (next && metresBetween(next[1].place, ride.pickup) < 10_000) this.offer(ride.rideId, next[0]);
    }
  }

  private driverRow(id: string): DriverRow {
    let row = this.drivers.get(id);
    if (!row) this.drivers.set(id, (row = { offer: null, until: 0, ride: null }));
    return row;
  }
  private free = (id: string) => {
    const row = this.driverRow(id);
    return !row.ride && (!row.offer || row.until + this.times.restMs < Date.now());
  };
  private outcome = (o: OfferRow): SearchOffer["outcome"] => o.said ?? (Date.parse(o.expiresAt) <= Date.now() ? "EXPIRED" : "OPEN");
  private name = (id: string) => this.people.find((p) => p.id === id)?.name ?? `Sim ${id.split("-")[1]}`;
  private car = (id: string) => {
    const p = this.people.find((q) => q.id === id);
    return { name: this.name(id), car: p?.car ?? "Grey Nissan Almera", plate: p?.plate ?? "SIM 001" };
  };

  private newRide(rider: string, t: { pickup: Place; destination: Place; metres: number; seconds: number; cents: number }, at = Date.now()) {
    const ride = {
      rideId: randomUUID(), rider, driverId: null, status: "MATCHING" as RideStatus, riderName: this.name(rider), driver: null, pickup: t.pickup, destination: t.destination, metres: t.metres, seconds: t.seconds, cents: t.cents, currency: "USD" as const,
      requestedAt: iso(at), matchBy: iso(at + this.times.matchMs), matchedAt: null, pickedUpAt: null, endedAt: null, cancelledBy: null, asked: 0,
    };
    this.rides.set(ride.rideId, ride);
    return ride as Ride & { rider: string; driverId: string | null };
  }

  private plain(ride: Ride & { rider: string; driverId: string | null }): Ride {
    const { rider: _r, driverId: _d, ...page } = ride;
    const asked = this.offers.filter((o) => o.rideId === ride.rideId && o.said !== "WITHDRAWN").length;
    return { ...page, asked: Math.max(asked, ride.asked) };
  }
  private page(ride: Ride & { rider: string; driverId: string | null }, ...extra: Fact[]) {
    const offers = this.offers.filter((o) => o.rideId === ride.rideId);
    const open = offers.find((o) => this.outcome(o) === "OPEN");
    const facts = [...extra];
    if (offers.length) facts.push(fact("region", "Region 85bcc353fffffff, shard 2 of 3; 2 regions asked"), fact("asked", `${offers.length} driver${offers.length === 1 ? "" : "s"} asked`));
    if (open) facts.push(fact("reserved", "Driver reserved until {at}", Date.parse(open.expiresAt)));
    if (ride.status === "NO_DRIVERS") facts.push(fact("minute-over", "Closed by ride-service: the minute was over"));
    return { ...this.plain(ride), serverTime: iso(Date.now()), facts };
  }
  private driverNow(id: string) {
    const row = this.driverRow(id);
    const now = Date.now();
    const open = this.offers.find((o) => o.offerId === row.offer && this.outcome(o) === "OPEN");
    const ride = row.ride ? this.rides.get(row.ride)! : null;
    const resting = row.offer && !open && row.until + this.times.restMs > now ? row.until + this.times.restMs : null;
    const of = open && this.rides.get(open.rideId)!;
    return {
      offer: open && of ? { offerId: open.offerId, rideId: of.rideId, riderName: of.riderName, pickup: of.pickup, metres: of.metres, seconds: of.seconds, cents: of.cents, currency: "USD", expiresAt: open.expiresAt } : null,
      ride: ride && this.plain(ride), restingUntil: resting && iso(resting), serverTime: iso(now), facts: resting ? [fact("resting", "Offer not answered: left alone until {at}", resting)] : [],
    };
  }

  // ── The gateway ──

  /** As the gateway's PagePolicy. */
  private policy(page: string): string {
    const scripts = [...page.matchAll(/<script(?![^>]*\ssrc=)[^>]*>([\s\S]*?)<\/script>/g)].map(([, s]) => ` 'sha256-${createHash("sha256").update(s).digest("base64")}'`).join("");
    return `default-src 'self'; script-src 'self'${scripts}; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; worker-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'`;
  }

  private async answer(req: IncomingMessage, res: ServerResponse) {
    const url = new URL(req.url!, "http://mock");
    if (url.pathname.startsWith("/api/")) return this.api(req, res, url);
    const types: Record<string, string> = { ".html": "text/html;charset=UTF-8", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml" };
    const asked = decodeURIComponent(url.pathname).slice(1);
    if (!built.has(asked) && path.extname(asked)) return void res.writeHead(404).end();
    const name = built.has(asked) ? asked : "index.html";
    res.writeHead(200, { "Content-Type": types[path.extname(name)] ?? "application/octet-stream", "Cache-Control": "no-cache", "Content-Security-Policy": this.policy(built.get("index.html")!.toString()), "X-Content-Type-Options": "nosniff", "Referrer-Policy": "no-referrer" });
    res.end(built.get(name));
  }

  private async api(req: IncomingMessage, res: ServerResponse, url: URL) {
    const method = req.method!;
    const chunks: Buffer[] = [];
    try {
      for await (const c of req) chunks.push(c as Buffer);
    } catch {
      return; // broke off halfway: nobody has asked for anything
    }
    const raw = Buffer.concat(chunks);
    const body = raw.length ? JSON.parse(raw.toString()) : undefined;
    const as = typeof req.headers["x-acting-as"] === "string" ? req.headers["x-acting-as"] : null;
    const op = operation(method, url.pathname);
    const call: ApiCall = { method, path: url.pathname, query: url.search, status: 0, as, body, at: Date.now() };
    this.calls.push(call);
    const say = async (status: number, value: unknown) => {
      call.status = status;
      const wrong = op?.answerWrong(status, value);
      if (wrong) this.violations.push(`${method} ${url.pathname} answered ${status}: ${wrong}`);
      await this.hold?.(call);
      res.writeHead(status, { "X-Trace-Id": randomUUID().replaceAll("-", ""), "Cache-Control": "no-store", ...(value === undefined ? {} : { "Content-Type": status >= 400 ? "application/problem+json" : "application/json" }), ...(status === 503 ? { "Retry-After": "1" } : {}) });
      res.end(value === undefined ? undefined : JSON.stringify(value));
    };
    try {
      const instead = this.instead?.(call);
      if (instead === "silence") return;
      if (instead && instead !== "lost") throw new Refused(instead.status, instead.code, instead.more);
      if (!op) throw new Refused(404, "not-found");
      const who = this.people.find((p) => p.id === as);
      if (op.role !== "anyone" && (!as || !this.demo)) throw new Refused(401, "not-signed-in");
      if (op.role === "dispatcher" && as !== "gwen") throw new Refused(403, "dispatchers-only");
      if (this.down.ride && op.service === "ride-service") throw new Refused(503, "database-unavailable");
      if (this.down.location && op.service === "location-service") throw new Refused(503, "positions-unavailable");
      if (this.down.city && op.service === "city") throw new Refused(502, "upstream-unavailable", { service: "city" });
      if (op.service === "ride-service" && !who) throw new Refused(401, "person-unknown");
      if (op.role === "rider" && who?.role === "DRIVER") throw new Refused(403, "riders-only");
      if (op.role === "driver" && who?.role !== "DRIVER") throw new Refused(403, "drivers-only");
      if (url.pathname === "/api/driver/push") return this.listen(res, as!, call);
      const wrong = op.requestWrong(body, url.searchParams);
      if (wrong) {
        this.violations.push(`${method} ${url.pathname} was asked: ${wrong}`);
        throw new Refused(400, "invalid-request", { errors: [{ field: "body", message: wrong }] });
      }
      const [status, value] = this.done(method, op.template, url, as ?? "", body);
      if (instead === "lost") {
        call.status = status;
        res.writeHead(status, { "Content-Type": "application/json", "Content-Length": "1000" });
        return void res.write("{", () => res.destroy());
      }
      await say(status, value);
    } catch (e) {
      if (!(e instanceof Refused)) throw e;
      await say(e.status, { type: "about:blank", title: e.code, status: e.status, detail: e.message, code: e.code, ...e.more });
    }
  }

  private listen(res: ServerResponse, driver: string, call: ApiCall) {
    call.status = 200;
    res.writeHead(200, { "Content-Type": "text/event-stream", "X-Trace-Id": randomUUID().replaceAll("-", "") });
    res.write("event: ready\ndata: {}\n\n");
    const all = this.streams.get(driver) ?? new Set();
    this.streams.set(driver, all.add(res));
    res.on("close", () => all.delete(res));
  }

  private done(method: string, template: string, url: URL, me: string, body: any): [number, unknown] {
    const parts = url.pathname.split("/");
    const now = Date.now();
    const mine = () => {
      const ride = this.rides.get(parts[3]);
      if (!ride || (ride.rider !== me && ride.driverId !== me)) throw new Refused(404, "not-found");
      return ride;
    };
    const release = (ride: { driverId: string | null; rideId: string }) => {
      const row = ride.driverId && this.driverRow(ride.driverId);
      if (row && row.ride === ride.rideId) row.ride = null;
    };
    const step = (from: RideStatus, to: RideStatus, at: "pickedUpAt" | "endedAt") => {
      const ride = mine();
      if (ride.driverId !== me) throw new Refused(404, "not-found");
      if (ride.status === from) Object.assign(ride, { status: to, [at]: iso(now) });
      else if (ride.status !== to) throw new Refused(409, "ride-changed", { rideStatus: ride.status });
      if (to === "COMPLETED") release(ride);
      return [200, this.page(ride)] as [number, unknown];
    };
    switch (`${method} ${template}`) {
      case "GET /api/meta":
        return [200, { app: "uber", name: "Kerbline", environment: "local", jaegerUrl: "http://localhost:31130", temporalUrl: "http://localhost:31127", lessonUrl: "https://example.org/lesson", apiDocs: "/swagger-ui.html", demo: this.demo }];
      case "GET /api/city/people":
        if (!this.demo) throw new Refused(404, "not-found");
        return [200, { items: this.people }];
      case "POST /api/fares": {
        if (!this.city.partners.maps) throw new Refused(503, "price-unavailable");
        const fareId = randomUUID();
        const fare = { rider: me, ...body, ...trip(body.pickup, body.destination), expiresAt: now + this.times.fareMs };
        this.fares.set(fareId, fare);
        const { rider: _, ...rest } = fare;
        return [201, { fareId, ...rest, currency: "USD", expiresAt: iso(fare.expiresAt), serverTime: iso(now) }];
      }
      case "POST /api/rides": {
        const fare = this.fares.get(body.fareId);
        if (!fare || fare.rider !== me) throw new Refused(404, "not-found");
        if (fare.rideId) return [200, this.page(this.rides.get(fare.rideId)!, fact("same-fare", "Same fare again: this ride already existed"))];
        if (fare.expiresAt <= now) throw new Refused(409, "fare-expired");
        const active = this.current(me);
        if (active) throw new Refused(409, "ride-active", { rideId: active.rideId });
        const ride = this.newRide(me, fare);
        fare.rideId = ride.rideId;
        return [201, this.page(ride, fact("handed-over", "Ride and search saved in one transaction"))];
      }
      case "GET /api/rides": {
        const all = [...this.rides.values()].filter((r) => OVER.includes(r.status) && (r.rider === me || r.driverId === me)).sort((a, b) => Date.parse(b.requestedAt) - Date.parse(a.requestedAt));
        const from = Number(url.searchParams.get("cursor") ?? 0);
        const limit = Number(url.searchParams.get("limit") ?? 20);
        return [200, { items: all.slice(from, from + limit).map((r) => this.plain(r)), nextCursor: from + limit < all.length ? String(from + limit) : null }];
      }
      case "GET /api/rides/current": {
        const ride = this.current(me);
        return [200, { ride: ride && this.plain(ride), serverTime: iso(now) }];
      }
      case "GET /api/rides/{rideId}":
        return [200, this.page(mine())];
      case "POST /api/rides/{rideId}/cancel": {
        const ride = mine();
        if (ride.status === body.while) {
          for (const o of this.offers) if (o.rideId === ride.rideId && this.outcome(o) === "OPEN") {
            Object.assign(o, { said: "WITHDRAWN", answeredAt: iso(now) });
            this.driverRow(o.driverId).offer = null;
          }
          Object.assign(ride, { status: "CANCELLED", endedAt: iso(now), cancelledBy: ride.rider === me ? "RIDER" : "DRIVER" });
          release(ride);
        } else if (ride.status !== "CANCELLED") throw new Refused(409, "ride-changed", { rideStatus: ride.status });
        return [200, this.page(ride)];
      }
      case "GET /api/rides/{rideId}/car": {
        const ride = mine();
        if (ride.status !== "MATCHED" && ride.status !== "PICKED_UP") throw new Refused(404, "not-found");
        if (this.down.location) throw new Refused(503, "car-unavailable");
        const seen = this.seen.get(ride.driverId!);
        return [200, { position: seen ? { ...seen.place, seenAt: iso(seen.at) } : null, serverTime: iso(now) }];
      }
      case "POST /api/rides/{rideId}/pickup":
        return step("MATCHED", "PICKED_UP", "pickedUpAt");
      case "POST /api/rides/{rideId}/complete":
        return step("PICKED_UP", "COMPLETED", "endedAt");
      case "GET /api/driver":
        return [200, this.driverNow(me)];
      case "POST /api/driver/back": {
        const row = this.driverRow(me);
        if (row.until <= now) row.offer = null;
        return [200, this.driverNow(me)];
      }
      case "PUT /api/driver/offers/{offerId}": {
        const offer = this.offers.find((o) => o.offerId === parts[4] && o.driverId === me);
        if (!offer) throw new Refused(404, "not-found");
        const ride = this.rides.get(offer.rideId)!;
        const row = this.driverRow(me);
        const before = this.outcome(offer);
        if (row.offer === offer.offerId) row.offer = null;
        if (body.answer === "DECLINE") {
          if (!offer.said) Object.assign(offer, { said: "DECLINED", answeredAt: iso(now) });
        } else if (before !== "ACCEPTED") {
          if (ride.status !== "MATCHING") throw new Refused(409, "ride-closed");
          if (before !== "OPEN") throw new Refused(409, "offer-over");
          Object.assign(offer, { said: "ACCEPTED", answeredAt: iso(now) });
          Object.assign(ride, { status: "MATCHED", matchedAt: iso(now), driverId: me, driver: this.car(me) });
          row.ride = ride.rideId;
        }
        return [200, this.driverNow(me)];
      }
      case "POST /api/driver/position": {
        const known = this.seen.get(me);
        if (this.ended.has(body.session) || (known?.session === body.session && known!.seq >= body.seq)) return [204, undefined];
        this.seen.set(me, { session: body.session, seq: body.seq, place: { lat: body.lat, lng: body.lng }, at: now });
        return [204, undefined];
      }
      case "POST /api/driver/off-duty":
        this.ended.add(body.session);
        if (this.seen.get(me)?.session === body.session) this.seen.delete(me);
        return [204, undefined];
      case "GET /api/dispatch/rides":
        return [200, { items: [...this.rides.values()].sort((a, b) => Date.parse(b.requestedAt) - Date.parse(a.requestedAt)).slice(0, Number(url.searchParams.get("limit"))).map((r) => ({ ride: this.plain(r), offers: this.offers.filter((o) => o.rideId === r.rideId).map(({ rideId: _, said: __, ...o }, i, all) => ({ ...o, outcome: this.outcome(this.offers.find((x) => x.offerId === all[i].offerId)!) })) })), serverTime: iso(now) }];
      case "GET /api/dispatch/drivers": {
        const [centre, radius] = [{ lat: Number(url.searchParams.get("lat")), lng: Number(url.searchParams.get("lng")) }, Number(url.searchParams.get("radiusMetres"))];
        const near = (p: Place) => metresBetween(p, centre) <= radius;
        const phones = [...this.seen].filter(([id, s]) => s.at > now - this.times.sayDriversAfterMs && !this.driverRow(id).ride && near(s.place)).map(([driverId, s]) => ({ driverId, position: { ...s.place, seenAt: iso(s.at) } }));
        return [200, {
          drivers: [...phones, ...this.sims.filter((s) => near(s.place)).map((s) => ({ driverId: s.id, position: { ...s.place, seenAt: iso(now) } }))],
          regions: REGIONS.map(([region, shard, lat, lng]) => ({ region, shard, border: hexagon({ lat: -26.23 + lat, lng: 28.07 + lng }) })), serverTime: iso(now), facts: [fact("regions-asked", "4 regions on 2 of 3 shards asked")],
        }];
      }
      case "GET /api/city":
        return [200, this.city];
      case "POST /api/city/drivers":
        for (let i = 0; i < body.count; i++) this.sims.push({ id: `sim-${this.sims.length}`, place: scattered(body.around, body.radiusMetres, i) });
        Object.assign(this.city.drivers, { onDuty: this.sims.length, silent: Math.floor((body.count * (body.silentPercent ?? 0)) / 100) });
        return [200, this.city];
      case "DELETE /api/city/drivers":
        this.sims = [];
        this.city.drivers = { onDuty: 0, silent: 0, onRide: 0 };
        return [200, this.city];
      case "POST /api/city/concert":
        if (this.city.concert && !this.city.concert.settledAt) throw new Refused(409, "concert-running");
        this.city.concert = { riders: body.riders, requested: body.riders, matched: Math.floor(body.riders * 0.6), nobody: 3, failed: 0, startedAt: iso(now), settledAt: null };
        return [202, this.city];
      case "PUT /api/city/partners/{partner}":
        this.city.partners[parts[4] as "maps" | "push"] = body.answering;
        return [200, this.city];
      default:
        throw new Refused(404, "not-found");
    }
  }
}

function trip(from: Place, to: Place) {
  const metres = metresBetween(from, to) * 1.3;
  const [m, s] = [Math.floor(metres), Math.floor(metres / 8.3)];
  return { metres: m, seconds: s, cents: 200 + Math.floor((m * 90) / 1000) + Math.floor((s * 20) / 60) };
}
/** About as large as an H3 cell of resolution 5. */
const hexagon = (middle: Place): Place[] => Array.from({ length: 6 }, (_, i) => ({ lat: middle.lat + 0.088 * Math.cos((i * Math.PI) / 3 + 0.3), lng: middle.lng + 0.098 * Math.sin((i * Math.PI) / 3 + 0.3) }));
const scattered = (around: Place, metres: number, i: number): Place => {
  const [far, turn] = [Math.sqrt(((i * 0.618) % 1) + 0.01) * metres, i * 2.4];
  return { lat: around.lat + (far * Math.cos(turn)) / 111_226, lng: around.lng + (far * Math.sin(turn)) / 99_800 };
};

export const CITY: Place = { lat: -26.2041, lng: 28.0473 };
/** So many metres north and east of the city's middle. */
export const off = (north: number, east: number, from = CITY): Place => ({ lat: Math.round((from.lat + north / 111_226) * 1e6) / 1e6, lng: Math.round((from.lng + east / 99_800) * 1e6) / 1e6 });
