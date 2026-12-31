import { Dispatcher, newSession, Person, type Answer, type Ride } from "./api.ts";
import { destinationOf, type Place } from "./geo.ts";
import { by, within } from "./wait.ts";

// Who is on the road: clearing it before and after a journey, and drivers' phones without a screen for the scripts. Without Playwright.

export const RIDERS = ["ada", "ben", "cas"] as const;
export const DRIVERS = ["dee", "eli", "finn"] as const;

/** Nobody has a ride under way, and the drivers have pressed "I'm back". */
export async function nobodyRides() {
  for (const id of [...RIDERS, "gwen"]) {
    const rider = new Person(id);
    await within(20, `${id} has no ride under way`, async () => {
      const ride = await rider.current();
      if (ride) await end(rider, ride);
      return !ride;
    });
  }
  for (const id of DRIVERS) {
    const driver = new Person(id);
    await within(20, `${id} is free and doesn't rest`, async () => {
      const { ride } = await driver.now();
      if (ride) await end(driver, ride);
      const now = await driver.back();
      return !now.ride && !now.offer && !now.restingUntil;
    });
  }
}
async function end(person: Person, ride: Ride) {
  if (ride.status === "MATCHING" || ride.status === "MATCHED") return void (await person.cancel(ride.rideId, ride.status));
  // After the pickup only its driver can end it.
  for (const id of DRIVERS) await new Person(id).call("POST", `/api/rides/${ride.rideId}/complete`);
}

/** The city's own drivers are sent home: who is on a ride finishes it first. */
export async function cityGoesHome(gwen = new Dispatcher()) {
  const home = async () => {
    const { onDuty, onRide } = (await gwen.city()).drivers;
    return onDuty === 0 && onRide === 0;
  };
  if (await home()) return;
  await gwen.json("DELETE", "/api/city/drivers");
  await within(120, "the city's drivers are home", home, 500);
}

export async function partnersAnswer(gwen = new Dispatcher()) {
  const { partners } = await gwen.city();
  for (const which of ["maps", "push"] as const) if (!partners[which]) await gwen.partner(which, true);
}

/** A driver's phone without a screen: pings every 5 s, or 2 s after one that wasn't taken, looks every second, and answers in one way. */
export class Phone {
  readonly person: Person;
  readonly place: Place;
  says: "ACCEPT" | "DECLINE" | "nothing";
  readonly pings: { at: number; status: number; code?: string }[] = [];
  /** Offers it has seen, by ride. */
  readonly seen = new Map<string, string>();
  readonly answers: Answer[] = [];
  private readonly session = newSession();
  private on = true;
  private loops: Promise<unknown>[] = [];

  constructor(id: string, place: Place, says: "ACCEPT" | "DECLINE" | "nothing") {
    [this.person, this.place, this.says] = [new Person(id), place, says];
  }

  async onDuty(): Promise<this> {
    await this.person.back();
    this.loops = [this.every(1000, () => this.look()), this.pinging()];
    await within(20, `${this.person.id} is on duty`, () => this.pings.some((p) => p.status === 204), 100);
    return this;
  }
  taken = (since: number) => this.pings.filter((p) => p.at >= since && p.status === 204).length;

  private async every(ms: number, what: () => Promise<unknown>) {
    while (this.on) {
      await what().catch(() => {}); // an outage: the next look is due
      await new Promise((r) => setTimeout(r, ms));
    }
  }
  private async pinging() {
    for (let seq = 1; this.on; seq++) {
      const at = Date.now();
      const { status, body } = await this.person.ping(this.session, seq, this.place).catch(() => ({ status: 0, body: null }) as Answer);
      this.pings.push({ at, status, code: body?.code });
      const next = at + (status === 204 ? 5000 : 2000);
      while (this.on && Date.now() < next) await new Promise((r) => setTimeout(r, 100));
    }
  }
  private async look() {
    const { offer } = await this.person.now();
    if (!offer || this.seen.get(offer.rideId) === offer.offerId) return;
    this.seen.set(offer.rideId, offer.offerId);
    if (this.says !== "nothing") this.answers.push(await this.person.answer(offer.offerId, this.says));
  }

  async offDuty() {
    this.on = false;
    await Promise.all(this.loops);
    await this.person.call("POST", "/api/driver/off-duty", { session: this.session }).catch(() => {});
  }
}

/** Requests the area's trip. */
export const requests = async (rider: Person, pickup: Place) => ({ at: Date.now(), id: (await rider.request(await rider.fare(pickup, destinationOf(pickup)))).rideId });
/** How a search ended, by then: matched, or nobody found. */
export const settled = (rider: Person, ride: string, deadline: number) =>
  by(deadline, `${rider.id}'s search is over`, async () => {
    const now = await rider.ride(ride);
    return now.status !== "MATCHING" && now;
  }, 500);
