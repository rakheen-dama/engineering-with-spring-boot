import type { OfferRow, RideRow } from "./infra.ts";

// "Never two at once", worked out from the times in the database (contracts/README.md, "The journeys against this", J8): an offer is open from
// offered_at to the earlier of answered_at and expires_at; a driver has a ride from matched_at to ended_at.

export interface Span {
  of: string;
  what: string;
  from: number;
  to: number; // Infinity: still going on
}

/** Spans of the same owner that overlap. One that begins in the very moment another ends doesn't. */
export function overlaps(spans: Span[]): string[] {
  const found: string[] = [];
  for (const [of, own] of Object.entries(Object.groupBy(spans, (s) => s.of))) {
    let last: Span | undefined;
    for (const s of own!.toSorted((a, b) => a.from - b.from || a.to - b.to)) {
      if (last && s.from < last.to) found.push(`${of} has two at once: ${s.what} began ${last.to === Infinity ? "while" : `${((last.to - s.from) / 1000).toFixed(3)} s before the end of`} ${last.what}${last.to === Infinity ? " was going on" : ""}`);
      if (!last || s.to > last.to) last = s;
    }
  }
  return found;
}

export const endOf = (o: OfferRow) => Math.min(o.answeredAt ?? Infinity, o.expiresAt);
const offerSpan = (of: string, o: OfferRow): Span => ({ of, what: `offer ${o.id} (${o.driver}, ride ${o.ride})`, from: o.offeredAt, to: endOf(o) });

export const rideHasTwoOffers = (offers: OfferRow[]) => overlaps(offers.map((o) => offerSpan(`ride ${o.ride}`, o)));
export const driverHasTwoOffers = (offers: OfferRow[]) => overlaps(offers.map((o) => offerSpan(`driver ${o.driver}`, o)));
export const driverHasTwoRides = (rides: RideRow[]) =>
  overlaps(rides.filter((r) => r.driver && r.matchedAt !== null).map((r) => ({ of: `driver ${r.driver}`, what: `ride ${r.id}`, from: r.matchedAt!, to: r.endedAt ?? Infinity })));

/** An offer that was answered or withdrawn says when. Without that nobody can tell how long it was open. */
export const withoutAnEnd = (offers: OfferRow[]) => offers.filter((o) => o.outcome && o.answeredAt === null).map((o) => `offer ${o.id} is ${o.outcome} and has no answered_at`);

export const neverTwo = (offers: OfferRow[], rides: RideRow[]) => [...withoutAnEnd(offers), ...rideHasTwoOffers(offers), ...driverHasTwoOffers(offers), ...driverHasTwoRides(rides)];

/** Rides that weren't settled (matched, or closed) within so many seconds of their request. */
export const notSettled = (rides: RideRow[], seconds: number) =>
  rides.filter((r) => !((r.matchedAt ?? r.endedAt ?? Infinity) - r.requestedAt <= seconds * 1000)).map((r) => `ride ${r.id} (${r.rider}, ${r.status})`);
