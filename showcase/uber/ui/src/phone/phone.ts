import type { DriverNow, Fact, Offer, Problem, Ride, RidePage } from "../app/types.ts";
import { money } from "../logic/format.ts";
import { rounded, towards, type Place } from "../logic/geo.ts";
import { DEADLINE_MS, persist, type Answer } from "../logic/http.ts";
import { LatestWord } from "../logic/latest.ts";
import { EventReader } from "./events.ts";
import { PING, PingRule } from "./rule.ts";

// A driver's phone (contracts/phone.md): where it is, its pings, its push messages, what it asks and when. It runs in a web
// worker, because a hidden tab's timers stand still for longer than a driver is remembered. Everything outside comes in
// through World, so that the tests can turn the clock.

export interface World {
  /** Milliseconds that only go forward. */
  now(): number;
  after(ms: number, then: () => void): () => void;
  /** As this driver. Never throws; status 0 is no answer. */
  ask(method: string, path: string, body: unknown, options: { deadlineMs: number; background: boolean }): Promise<Answer>;
  /** Opens the push stream; `ended` once, however it ends. Returns "close". */
  push(heard: (text: string) => void, ended: () => void): () => void;
  /** This driver's lock, if no other tab has it. Returns "let go". */
  lock(): Promise<(() => void) | null>;
  /** When no other tab has it any more. */
  unlocked(): Promise<void>;
  session(): string;
  tell(snapshot: Snapshot): void;
}

export type Duty = "off" | "on" | "not-found" | "elsewhere" | "refused";
export type Doing = "accept" | "decline" | "pick-up" | "finish" | "cancel" | "back";
export type News = "offer-gone" | "too-late" | "ride-cancelled" | "you-cancelled" | "finished";

/** What the page shows. Times are what was left when this was told: the page's clock and the worker's begin differently. */
export interface Snapshot {
  duty: Duty;
  /** Why the phone went off duty by itself. */
  refusal: string | null;
  goingOff: boolean;
  place: Place | null;
  pings: number;
  shiftMs: number;
  /** ride-service has said how the driver stands. */
  heard: boolean;
  /** Said when ride-service can't say how the driver stands. */
  notAnswering: string | null;
  offer: Offer | null;
  offerLeftMs: number;
  ride: Ride | null;
  restingUntil: string | null;
  restLeftMs: number;
  facts: Fact[];
  news: { kind: News; text: string } | null;
  doing: Doing | null;
  /** What went wrong with the last thing the driver did. */
  failure: string | null;
  /** Nothing goes on any more: the page may end the worker. */
  idle: boolean;
}

/** What the driver has pressed, until it is answered, or until another answer shows what has become of it. */
interface Action {
  doing: Doing;
  settled: () => boolean;
}

const LOOK_MS = 1_000;
const POLL_MS = 2_000;
const LINGER_MS = 10_000;
const PUSH = { silentMs: 6_000, againMs: 1_000 };
const METRES_PER_SECOND = 12;
/** A laptop that slept didn't drive. */
const LONGEST_STEP_S = 5;

const UNHEARD = "That didn't get through. Try again.";
const NOT_ANSWERING = "Kerbline isn't answering. Your ride isn't lost.";

export class Phone {
  /** Metres a second on the way to a pickup or a destination. */
  speed = METRES_PER_SECOND;

  private readonly world: World;
  private duty: Duty = "off";
  private refusal: string | null = null;
  private place: Place | null = null;
  private movedAt = 0;

  // One time on duty.
  private shift: { session: string; seq: number; since: number; rule: PingRule } | null = null;
  private underWay: Promise<void> | null = null;
  private stopLooking = () => {};
  private stopRepeat: (() => void) | null = null;
  private goingOff = false;
  /** Pressed while an acceptance was under way: only its answer says whether there is a ride. */
  private offUnlessRide = false;
  private letGo: (() => void) | null = null;
  private takingLock = false;

  private closePush: (() => void) | null = null;
  private stopLinger: (() => void) | null = null;

  // What ride-service said last.
  private offer: Offer | null = null;
  private offerEnds = 0;
  private ride: Ride | null = null;
  private restingUntil: string | null = null;
  private restEnds = 0;
  private facts: Fact[] = [];
  private heard = false;
  private unanswered = 0;
  private notAnswering: string | null = null;
  /** Offers that are answered or gone: never shown again, whatever overtakes what. */
  private readonly past = new Set<string>();
  /** A ride that isn't in the answer any more, until we know what became of it. */
  private missing: string | null = null;

  private asking = false;
  private askAgain = false;
  private stopPoll = () => {};
  /** For everything that says how the driver or their ride stands. */
  private readonly latest = new LatestWord();

  private news: Snapshot["news"] = null;
  private action: Action | null = null;
  private failure: string | null = null;

  constructor(world: World) {
    this.world = world;
  }

  /** The page is open: how does the driver stand? */
  open() {
    this.look();
    this.tell();
  }

  // ── On and off duty ──

  /** `pressed`: the driver did it, so a rest is over. Otherwise the page was opened again. */
  async goOnDuty(place: Place, pressed: boolean) {
    if (this.shift || this.goingOff || this.takingLock) return;
    if (!this.letGo) {
      this.takingLock = true;
      this.letGo = await this.world.lock();
      this.takingLock = false;
      if (!this.letGo) return this.elsewhere();
    }
    this.stopLinger?.();
    this.stopLinger = null;
    Object.assign(this, { duty: "on", refusal: null, failure: null, news: null, place, movedAt: this.world.now() });
    this.shift = { session: this.world.session(), seq: 0, since: this.world.now(), rule: new PingRule() };
    this.offUnlessRide = false;
    if (pressed) {
      const ticket = this.latest.asking();
      void this.ask("POST", "/api/driver/back").then(({ status, json }) => status === 200 && this.hear(ticket, json as DriverNow));
    }
    if (this.closePush) this.look();
    else this.openPush(); // and `ready` makes it look
    this.tick();
  }

  private elsewhere() {
    this.duty = "elsewhere";
    this.stopPoll();
    this.tell();
    void this.world.unlocked().then(() => {
      if (this.duty !== "elsewhere") return;
      this.duty = "off";
      this.look();
      this.tell();
    });
  }

  /** Not during a ride. */
  async goOffDuty() {
    const { shift } = this;
    if (!shift || this.goingOff || this.ride) return;
    this.offUnlessRide = this.action?.doing === "accept";
    if (this.offUnlessRide) return;
    this.goingOff = true;
    this.stopPings();
    if (this.offer) this.declineQuietly(this.offer.offerId);
    this.offer = null;
    this.tell();
    await this.underWay;
    let gone = false;
    for (let tries = 0; tries < 3 && !gone; tries++) {
      if (tries > 0) await this.pause(500);
      gone = (await this.world.ask("POST", "/api/driver/off-duty", { session: shift.session }, { deadlineMs: 2_000, background: false })).status === 204;
    }
    this.failure = gone ? null : "Kerbline didn't hear that you went off duty. Riders stop finding you within 30 seconds.";
    this.goingOff = false;
    this.duty = "off";
    this.shift = null;
    // A search may have chosen this driver a moment before: until that is over, what comes is declined.
    this.stopLinger = this.world.after(LINGER_MS, () => this.letEverythingGo());
    this.tell();
  }

  private stopPings() {
    this.stopLooking();
    this.stopRepeat?.();
    this.stopRepeat = null;
  }

  private letEverythingGo() {
    this.stopLinger = null;
    this.closePush?.();
    this.closePush = null;
    this.letGo?.();
    this.letGo = null;
    this.tell();
  }

  private get lingering() {
    return this.goingOff || this.stopLinger !== null;
  }

  // ── Where the car is ──

  /** The driver puts the car somewhere else. On a ride it drives by itself. */
  putAt(place: Place) {
    if (this.ride && this.shift) return;
    this.place = place;
    this.tell();
  }

  private drive() {
    const now = this.world.now();
    const seconds = Math.min((now - this.movedAt) / 1000, LONGEST_STEP_S);
    this.movedAt = now;
    if (this.place && this.ride) this.place = towards(this.place, this.ride.status === "PICKED_UP" ? this.ride.destination : this.ride.pickup, seconds * this.speed);
  }

  private tick() {
    const { shift } = this;
    if (!shift || this.goingOff) return;
    this.stopLooking = this.world.after(LOOK_MS, () => this.tick());
    this.drive();
    const due = shift.rule.look(this.place!, this.world.now());
    if (due && !this.underWay && !this.stopRepeat) this.ping();
    if (this.duty === "on" || this.duty === "not-found") this.duty = shift.rule.notFound(this.world.now()) ? "not-found" : "on";
    this.tell();
  }

  private ping() {
    const shift = this.shift!;
    const place = this.place!;
    const sentAt = this.world.now();
    shift.seq++;
    this.underWay = this.world.ask("POST", "/api/driver/position", { session: shift.session, seq: shift.seq, ...rounded(place) }, { deadlineMs: PING.deadlineMs, background: true }).then(({ status, json }) => {
      this.underWay = null;
      if (this.shift !== shift) return;
      const problem = json as Problem | null;
      if (status === 204) {
        shift.rule.heard(place, sentAt);
        if (this.duty === "not-found") {
          this.duty = "on";
          this.tell();
        }
      } else if ([400, 401, 403].includes(status) && problem?.code) this.refuse(problem.detail ?? "Kerbline refuses this phone.");
      else {
        shift.rule.notHeard(sentAt);
        if (this.goingOff) return;
        this.stopRepeat = this.world.after(Math.max(0, sentAt + PING.againMs - this.world.now()), () => {
          this.stopRepeat = null;
          this.drive();
          this.ping();
        });
      }
    });
  }

  /** It won't get better by asking again. */
  private refuse(why: string) {
    this.stopPings();
    this.shift = null;
    this.goingOff = false;
    this.duty = "refused";
    this.refusal = why;
    this.letEverythingGo();
  }

  // ── Push ──

  private openPush() {
    const reader = new EventReader();
    let over = false;
    let close = () => {};
    let forget = () => {};
    const ended = () => {
      if (over) return;
      over = true;
      forget();
      close();
      if (this.closePush === end) this.closePush = this.world.after(PUSH.againMs, () => this.openPush());
    };
    const stillThere = () => {
      forget();
      forget = this.world.after(PUSH.silentMs, ended);
    };
    const end = () => {
      over = true;
      forget();
      close();
    };
    this.closePush = end;
    stillThere();
    close = this.world.push((text) => {
      if (over) return;
      stillThere();
      for (const { type, data } of reader.read(text)) this.pushed(type, data);
    }, ended);
  }

  private pushed(type: string, data: string) {
    if (type === "offer" && this.lingering) {
      const offerId = offerIn(data);
      if (offerId) this.declineQuietly(offerId);
    } else if (type === "ready" || type === "offer") this.look();
  }

  private declineQuietly(offerId: string) {
    if (this.past.has(offerId)) return;
    this.past.add(offerId);
    void persist(() => this.ask("PUT", `/api/driver/offers/${offerId}`, { answer: "DECLINE" }), (ms) => this.pause(ms));
  }

  // ── How the driver stands ──

  /** Now; and if one is being asked, again after it: it may have been answered before what we look for. */
  private look() {
    this.stopPoll();
    if (this.asking) {
      this.askAgain = true;
      return;
    }
    this.asking = true;
    const ticket = this.latest.asking();
    void this.ask("GET", "/api/driver", undefined, true).then(async ({ status, json }) => {
      if (status === 200) {
        if (!this.hear(ticket, json as DriverNow)) this.askAgain = true;
      } else {
        const refusal = (status === 401 || status === 403) && (json as Problem | null)?.detail;
        // One that got lost is nothing to talk about while there is something on the screen.
        if (++this.unanswered > 1 || !this.heard) this.notAnswering = refusal || NOT_ANSWERING;
      }
      if (this.missing) await this.findOut(this.missing);
      this.asking = false;
      if (this.askAgain) {
        this.askAgain = false;
        this.look();
      } else this.plan();
      this.tell();
    });
  }

  private plan() {
    this.stopPoll();
    if (this.duty !== "elsewhere" && (this.offer || this.ride || this.missing || this.unanswered)) this.stopPoll = this.world.after(POLL_MS, () => this.look());
  }

  /** Any answer about how the driver or their ride stands comes in here, whatever was asked. False: it was overtaken. */
  private hear(ticket: number, said: DriverNow | RidePage): boolean {
    const counts = this.latest.counts(ticket, said.serverTime);
    if (counts) {
      if ("rideId" in said) this.takeRide(said);
      else this.take(said);
      if (this.action?.settled()) this.endAction();
      this.plan();
    }
    this.tell();
    return counts;
  }

  private take(now: DriverNow) {
    const [offerBefore, rideBefore] = [this.offer, this.ride];
    const received = this.world.now();
    const left = (iso: string) => received + Date.parse(iso) - Date.parse(now.serverTime);
    this.heard = true;
    this.notAnswering = null;
    this.unanswered = 0;
    this.facts = now.facts;
    this.restingUntil = now.restingUntil;
    if (now.restingUntil) this.restEnds = left(now.restingUntil);

    if (offerBefore && offerBefore.offerId !== now.offer?.offerId) {
      this.past.add(offerBefore.offerId);
      this.failure = null;
      if (now.ride?.rideId !== offerBefore.rideId && !this.action) this.say("offer-gone", "This offer has ended.");
    }
    if (rideBefore && rideBefore.rideId !== now.ride?.rideId) {
      this.missing = rideBefore.rideId;
      this.failure = null;
    }

    if (this.missing === now.ride?.rideId) this.missing = null;
    this.ride = now.ride;
    this.offer = null;
    if (now.offer && this.lingering) this.declineQuietly(now.offer.offerId);
    else if (now.offer && !this.past.has(now.offer.offerId)) {
      this.offer = now.offer;
      this.offerEnds = left(now.offer.expiresAt);
    }
    const isNew = (this.offer && this.offer.offerId !== offerBefore?.offerId) || (this.ride && this.ride.rideId !== rideBefore?.rideId);
    if (isNew) this.news = this.failure = null;
  }

  private async findOut(rideId: string) {
    const { status, json } = await this.ask("GET", `/api/rides/${rideId}`, undefined, true);
    if (this.missing !== rideId) return;
    if (status !== 200 && status !== 404) return; // asked again with the next look
    this.missing = null;
    if (status !== 200 || this.ride) return;
    const ride = json as RidePage;
    // It isn't over: what took it from the screen was read before the acceptance was saved.
    if (ride.status === "MATCHED" || ride.status === "PICKED_UP") this.askAgain = true;
    else this.ended(ride);
  }

  private takeRide(ride: RidePage) {
    if (ride.status === "MATCHED" || ride.status === "PICKED_UP") {
      this.ride = ride;
      return;
    }
    if (this.ride?.rideId !== ride.rideId) return;
    this.ride = null;
    this.ended(ride);
  }

  private ended(ride: Ride) {
    if (ride.status === "COMPLETED") this.say("finished", `${ride.riderName} has arrived. This ride pays ${money(ride.cents)}.`);
    else if (ride.cancelledBy === "RIDER") this.say("ride-cancelled", "The rider has cancelled. You are free.");
    else if (ride.cancelledBy === "DRIVER") this.say("you-cancelled", "You cancelled this ride. You are free.");
  }

  private say(kind: News, text: string) {
    this.news = { kind, text };
  }

  // ── What the driver does ──

  accept() {
    const { offer } = this;
    if (!offer) return;
    this.act({ doing: "accept", settled: () => this.ride?.rideId === offer.rideId || this.isAnother(offer) }, "PUT", `/api/driver/offers/${offer.offerId}`, { answer: "ACCEPT" }, {
      // Not tried any more once the offer has ended, nor when a look has the ride already.
      worthIt: (open) => open && this.world.now() < this.offerEnds,
      refused: (problem) => {
        if (problem.code !== "offer-over" && problem.code !== "ride-closed") return false;
        this.isOver(offer);
        this.say("too-late", problem.detail ?? "Too late: this offer has ended.");
        return true;
      },
      offer,
    });
  }

  decline() {
    const { offer } = this;
    if (!offer) return;
    // Said until it is heard, also after the offer has ended: a late no ends the rest.
    this.act({ doing: "decline", settled: () => this.offer?.offerId !== offer.offerId }, "PUT", `/api/driver/offers/${offer.offerId}`, { answer: "DECLINE" }, { worthIt: () => true, done: () => this.isOver(offer), offer });
  }

  back() {
    this.act({ doing: "back", settled: () => !this.restingUntil }, "POST", "/api/driver/back", undefined, { done: () => (this.news = null) });
  }

  pickUp() {
    this.step("pick-up", "pickup", (ride) => ride.status !== "MATCHED");
  }

  finish() {
    this.step("finish", "complete", () => false);
  }

  cancel() {
    this.step("cancel", "cancel", (ride) => ride.status !== "MATCHED", { while: "MATCHED" });
  }

  /** A step of the ride on the screen; `past` says that this ride is beyond it. A ride that is gone always is. */
  private step(doing: Doing, path: string, past: (ride: Ride) => boolean, body?: unknown) {
    const { ride } = this;
    if (ride) this.act({ doing, settled: () => this.ride?.rideId !== ride.rideId || past(this.ride) }, "POST", `/api/rides/${ride.rideId}/${path}`, body);
  }

  private isAnother = (offer: Offer) => this.offer !== null && this.offer.offerId !== offer.offerId;

  /** This one offer, and no other that may be on the screen by now. */
  private isOver(offer: Offer) {
    this.past.add(offer.offerId);
    if (this.offer?.offerId === offer.offerId) this.offer = null;
  }

  /**
   * One thing at a time, asked until it is answered, or as long as it is worth it: by default while it is open. Once it was
   * settled by another answer, its own may still tell something, but it is no failure any more.
   */
  private act(action: Action, method: string, path: string, body?: unknown, { worthIt = (open: boolean) => open, refused = (_: Problem) => false as boolean, done = () => {}, offer }: { worthIt?: (open: boolean) => boolean; refused?: (problem: Problem) => boolean; done?: () => void; offer?: Offer } = {}) {
    if (this.action) return;
    this.action = action;
    this.failure = null;
    this.tell();
    const isOpen = () => this.action === action;
    let ticket = 0;
    const send = () => {
      ticket = this.latest.asking();
      return this.ask(method, path, body);
    };
    void persist(send, (ms) => this.pause(ms), () => worthIt(isOpen())).then(({ status, json }) => {
      if (status === 200) {
        done();
        if (!this.hear(ticket, json as DriverNow | RidePage)) this.look();
        if (isOpen()) this.endAction();
      } else if (isOpen()) {
        const problem = (json ?? {}) as Problem;
        if (!refused(problem) && problem.code !== "ride-changed") {
          if (offer && this.offer?.offerId !== offer.offerId) this.say("offer-gone", "This offer has ended.");
          else this.failure = status === 0 || status >= 500 ? UNHEARD : (problem.detail ?? UNHEARD);
        }
        this.endAction();
        this.look();
      }
      this.tell();
    });
  }

  private endAction() {
    this.action = null;
    if (!this.offUnlessRide) return;
    this.offUnlessRide = false;
    void this.goOffDuty(); // which isn't possible during a ride
  }

  // ──

  private ask(method: string, path: string, body?: unknown, background = false) {
    return this.world.ask(method, path, body, { deadlineMs: DEADLINE_MS, background });
  }

  private pause(ms: number) {
    return new Promise<void>((then) => void this.world.after(ms, then));
  }

  private tell() {
    const now = this.world.now();
    const { duty, refusal, goingOff, place, heard, notAnswering, offer, ride, restingUntil, facts, news, action, failure } = this;
    this.world.tell({
      duty, refusal, goingOff, place: place && rounded(place), pings: this.shift?.seq ?? 0, shiftMs: this.shift ? now - this.shift.since : 0, heard, notAnswering, offer, offerLeftMs: offer ? this.offerEnds - now : 0, ride, restingUntil,
      restLeftMs: restingUntil ? this.restEnds - now : 0, facts, news, doing: action?.doing ?? null, failure, idle: !this.shift && !this.closePush,
    });
  }
}

function offerIn(data: string): string | null {
  try {
    const { offerId } = JSON.parse(data) as { offerId?: unknown };
    return typeof offerId === "string" ? offerId : null;
  } catch {
    return null;
  }
}
