import { useCallback, useRef, useState } from "react";
import { ApiError } from "../logic/apiError";
import { LatestWord } from "../logic/latest";
import { hasCar, isOver, later, movedOn } from "../logic/ride";
import { POLL_MS, useAction, useClient, useRepeat } from "./live";
import type { CarAnswer, CurrentRide, Fare, Position, Ride, RidePage, RideStatus } from "./types";
import type { Place } from "../logic/geo";

// A rider's page (contracts/phone.md, "What a rider's page asks").

export interface HeardRide { ride: RidePage; /** performance.now() when it was heard. */ at: number }
export interface HeardFare { fare: Fare; endsAt: number }
export type CarNow = { position: Position; agoMs: number } | "unknown" | null;

/** One lost answer is no news while there is a ride on the screen. */
const LOST = 2;

export function useRider() {
  const client = useClient();
  const [heard, setHeard] = useState<HeardRide | null>(null);
  const [opened, setOpened] = useState(false);
  const [unanswered, setUnanswered] = useState<{ times: number; error: unknown }>({ times: 0, error: null });
  const [car, setCar] = useState<CarNow>(null);
  const [fare, setFare] = useState<HeardFare | null>(null);
  const [note, setNote] = useState<{ text: string; status?: RideStatus } | null>(null);
  /** The newest there is about any ride of this rider; also after it was read, so that nothing older comes back. */
  const known = useRef<HeardRide | null>(null);
  /** The state the ride was in when "cancel" was pressed. */
  const pressedIn = useRef<RideStatus | null>(null);
  const cancelling = useAction();

  const hear = useCallback((ride: RidePage) => {
    const next = later(known.current?.ride ?? null, ride);
    if (next !== ride) return;
    if (!hasCar(ride.status)) setCar(null);
    setHeard((known.current = { ride, at: performance.now() }));
    if (pressedIn.current && pressedIn.current !== ride.status) {
      // Whatever the cancellation is still waiting for: this is what has become of it.
      pressedIn.current = null;
      cancelling.drop();
      if (ride.status !== "CANCELLED") setNote({ text: movedOn(ride.status), status: ride.status });
    }
  }, [cancelling.drop]);
  const failed = (error: unknown) => {
    if (!(error instanceof ApiError && error.dropped)) setUnanswered((u) => ({ times: u.times + 1, error }));
  };
  const answered = () => setUnanswered((u) => (u.times ? { times: 0, error: null } : u));

  // A ride under way is there at once, whatever this page knew.
  const open = useRef(false);
  const lookForRide = useRepeat(async (again) => {
    try {
      const { ride, serverTime } = await client.get<CurrentRide>("/api/rides/current", again);
      if (ride) {
        hear({ ...ride, serverTime, facts: [] });
        // Asked for from here, and the answer got lost: this is it.
        asking.drop();
        setFare(null);
      }
      open.current = true;
      setOpened(true);
      answered();
    } catch (e) {
      failed(e);
    }
  }, () => (open.current ? null : POLL_MS), "current");

  const ride = heard?.ride ?? null;
  const active = ride && !isOver(ride.status) ? ride.rideId : null;
  const look = useRepeat(async (again) => {
    try {
      hear(await client.get<RidePage>(`/api/rides/${active}`, again));
      answered();
    } catch (e) {
      if (known.current?.ride.rideId === active) failed(e);
    }
  }, () => (known.current && isOver(known.current.ride.status) ? null : POLL_MS), active);

  // On its own: the ride never waits for the car.
  const lastSeen = useRef(new LatestWord());
  useRepeat(async (again) => {
    let now: CarNow = "unknown";
    const ticket = lastSeen.current.asking();
    try {
      const { position, serverTime } = await client.get<CarAnswer>(`/api/rides/${active}/car`, again);
      if (!lastSeen.current.counts(ticket, serverTime)) return;
      if (position) now = { position, agoMs: Date.parse(serverTime) - Date.parse(position.seenAt) };
    } catch (e) {
      if (ticket !== lastSeen.current.asking() || (e instanceof ApiError && e.dropped)) return;
    }
    if (known.current?.ride.rideId === active && hasCar(known.current.ride.status)) setCar(now);
  }, () => POLL_MS, active && ride && hasCar(ride.status) ? active : null);

  const pricing = useAction();
  const estimate = (pickup: Place, destination: Place) =>
    pricing.run(async (mine) => {
      setFare(null);
      setNote(null);
      setHeard(null); // the last ride is over, and read
      asking.drop();
      const fare = await client.insist<Fare>("POST", "/api/fares", { pickup, destination }, mine);
      if (mine()) setFare({ fare, endsAt: performance.now() + Date.parse(fare.expiresAt) - Date.parse(fare.serverTime) });
    });

  const asking = useAction();
  const request = () =>
    asking.run(async () => {
      if (!fare) return;
      setNote(null);
      try {
        hear(await client.insist<RidePage>("POST", "/api/rides", { fareId: fare.fare.fareId }));
        setFare(null);
      } catch (e) {
        if (!(e instanceof ApiError)) throw e;
        if (e.code === "ride-active" && e.problem.rideId) {
          hear(await client.insist<RidePage>("GET", `/api/rides/${e.problem.rideId}`));
          setFare(null);
          setNote({ text: "You already have a ride. Here it is.", status: known.current?.ride.status });
        } else if (e.code === "fare-expired" || e.code === "not-found") setFare({ ...fare, endsAt: performance.now() });
        else {
          // Not answered isn't refused: there may be a ride.
          open.current = false;
          void lookForRide();
          throw e;
        }
      }
    });

  const cancel = (seen: Ride) =>
    cancelling.run(async (mine) => {
      setNote(null);
      pressedIn.current = seen.status;
      try {
        hear(await client.insist<RidePage>("POST", `/api/rides/${seen.rideId}/cancel`, { while: seen.status }, mine));
      } catch (e) {
        if (mine()) pressedIn.current = null;
        if (!(e instanceof ApiError && e.code === "ride-changed")) throw e;
        if (!mine()) return;
        await look();
        if (mine()) setNote({ text: movedOn(e.problem.rideStatus), status: known.current?.ride.status });
      }
    });

  return {
    opened, heard, car, fare, estimate, request, cancel, pricing, asking, cancelling,
    /** Until the ride moves on again. */
    note: note && note.status === ride?.status ? note.text : null,
    /** Another trip is on the screen: a price that is there, or on its way, isn't its price. */
    anotherTrip: () => {
      pricing.drop();
      setFare(null);
    },
    notAnswering: unanswered.times >= LOST || (!opened && unanswered.times > 0) ? unanswered.error : null,
  };
}
