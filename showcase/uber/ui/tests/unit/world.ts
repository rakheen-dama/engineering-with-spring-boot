import { readFileSync } from "node:fs";
import type { DriverNow, Offer, Ride, RidePage } from "../../src/app/types.ts";
import type { Answer } from "../../src/logic/http.ts";
import { Phone, type Snapshot, type World } from "../../src/phone/phone.ts";

export const contract = (file: string) => JSON.parse(readFileSync(new URL(`../../../contracts/${file}`, import.meta.url), "utf8"));
export const at = (ms: number) => new Date(Date.UTC(2026, 11, 30, 9) + ms).toISOString();

interface Request { method: string; path: string; body: any; at: number; answered?: number }
type Reply = Answer | "silence";
const problem = (status: number, code: string, detail = code, more = {}): Answer => ({ status, json: { title: code, status, detail, code, ...more } });
export { problem };

/** Time, the network and the other tabs, turned by hand. */
export class FakeWorld implements World {
  time = 0;
  now = () => this.time;
  timers: { at: number; n: number; then: () => void }[] = [];
  requests: Request[] = [];
  told: Snapshot[] = [];
  /** What ride-service would say. */
  stands: { offer: Offer | null; ride: Ride | null; restingUntil: string | null } = { offer: null, ride: null, restingUntil: null };
  rides = new Map<string, RidePage>();
  /** An answer instead of the usual one; "silence" until the deadline. */
  instead: (r: Request) => Reply | undefined = () => undefined;
  /** How long an answer takes. */
  delay: (r: Request) => number = () => 0;
  streams: { heard: (text: string) => void; ended: () => void; open: boolean; at: number }[] = [];
  beats = true;
  locked: "free" | "mine" | "theirs" = "free";
  private whenFree: (() => void)[] = [];
  private n = 0;
  phone = new Phone(this);

  after = (ms: number, then: () => void) => {
    const timer = { at: this.time + ms, n: this.n++, then };
    this.timers.push(timer);
    return () => void (this.timers = this.timers.filter((t) => t !== timer));
  };
  ask = async (method: string, path: string, body: unknown, { deadlineMs }: { deadlineMs: number }): Promise<Answer> => {
    const request: Request = { method, path, body, at: this.time };
    this.requests.push(request);
    const wait = (ms: number) => new Promise<void>((ok) => void this.after(ms, ok));
    const reply = this.instead(request) ?? this.usual(request);
    const ms = this.delay(request);
    if (reply === "silence" || ms >= deadlineMs) {
      await wait(deadlineMs);
      return { status: 0, json: null };
    }
    if (ms) await wait(ms);
    request.answered = reply.status;
    return reply;
  };
  push = (heard: (text: string) => void, ended: () => void) => {
    const stream = { heard, ended, open: true, at: this.time };
    this.streams.push(stream);
    const beat = () => {
      if (stream.open && this.beats) stream.heard(": beat\n\n");
      if (stream.open) this.after(2000, beat);
    };
    this.after(0, () => stream.open && this.beats && (stream.heard("event: ready\ndata: {}\n\n"), beat()));
    return () => void (stream.open = false);
  };
  lock = async () => {
    if (this.locked !== "free") return null;
    this.locked = "mine";
    return () => void (this.locked = "free");
  };
  unlocked = () => new Promise<void>((ok) => void this.whenFree.push(ok));
  theyLetGo() {
    this.locked = "free";
    this.whenFree.splice(0).forEach((ok) => ok());
  }
  session = () => `session-${++this.n}`;
  tell = (s: Snapshot) => void this.told.push(s);

  driverNow = (): DriverNow => ({ ...this.stands, serverTime: at(this.time), facts: [] });
  private usual({ method, path }: Request): Answer {
    if (path === "/api/driver/position" || path === "/api/driver/off-duty") return { status: 204, json: null };
    if (path.startsWith("/api/driver")) return { status: 200, json: this.driverNow() };
    const ride = this.rides.get(path.split("/")[3]);
    if (!ride) return problem(404, "not-found");
    const step = path.split("/")[4];
    if (method === "POST") {
      Object.assign(ride, step === "pickup" ? { status: "PICKED_UP" } : step === "complete" ? { status: "COMPLETED" } : { status: "CANCELLED", cancelledBy: "DRIVER" });
      this.stands.ride = ride.status === "PICKED_UP" ? ride : null;
    }
    return { status: 200, json: { ...ride, serverTime: at(this.time), facts: [] } };
  }

  /** Lets time pass, everything in its order. */
  async pass(ms: number) {
    const end = this.time + ms;
    for (;;) {
      await settled();
      const [next] = this.timers.filter((t) => t.at <= end).sort((a, b) => a.at - b.at || a.n - b.n);
      if (!next) break;
      this.timers = this.timers.filter((t) => t !== next);
      this.time = Math.max(this.time, next.at);
      next.then();
    }
    this.time = end;
    await settled();
  }

  get last() {
    return this.told.at(-1)!;
  }
  pushOffer = (offerId: string) => this.streams.filter((s) => s.open).forEach((s) => s.heard(`event: offer\ndata: {"offerId":"${offerId}","expiresAt":"${at(this.time + 10_000)}"}\n\n`));
  of = (method: string, path: string) => this.requests.filter((r) => r.method === method && r.path === path);
  pings = () => this.of("POST", "/api/driver/position");
}

const settled = async () => {
  for (let i = 0; i < 30; i++) await Promise.resolve();
};

export const HERE = { lat: -26.2041, lng: 28.0473 };
const trip = { riderName: "Ada", pickup: { lat: -26.2041, lng: 28.0513 }, metres: 6500, seconds: 783, cents: 1046, currency: "USD" as const };
export const anOffer = (offerId: string, endsAt: number, rideId = `ride-of-${offerId}`): Offer => ({ offerId, rideId, ...trip, expiresAt: at(endsAt) });
export const aRide = (rideId: string, status: Ride["status"] = "MATCHED"): RidePage => ({
  rideId, status, ...trip, driver: { name: "Dee", car: "Blue Toyota Corolla", plate: "KRB 104" }, destination: { lat: -26.177128, lng: 28.087382 }, requestedAt: at(0), matchBy: at(60_000), matchedAt: at(5000), pickedUpAt: null, endedAt: null, cancelledBy: null, asked: 1,
  serverTime: at(0), facts: [],
});
