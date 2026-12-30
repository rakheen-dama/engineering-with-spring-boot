import type { Ride, RideStatus } from "../app/types.ts";

const ORDER: Record<RideStatus, number> = { MATCHING: 0, MATCHED: 1, PICKED_UP: 2, COMPLETED: 3, CANCELLED: 3, NO_DRIVERS: 3 };
export const isOver = (status: RideStatus) => ORDER[status] === 3;
export const hasCar = (status: RideStatus) => status === "MATCHED" || status === "PICKED_UP";

/**
 * Answers may overtake each other. A ride never goes back, so the one that is further on is the later one; and a rider has one
 * ride at a time, so of two rides the one that was asked for later is.
 */
export function later<T extends Ride & { serverTime: string }>(known: T | null, heard: T): T {
  if (!known) return heard;
  if (known.rideId !== heard.rideId) return Date.parse(heard.requestedAt) > Date.parse(known.requestedAt) ? heard : known;
  const ahead = ORDER[heard.status] - ORDER[known.status];
  return ahead > 0 || (ahead === 0 && Date.parse(heard.serverTime) >= Date.parse(known.serverTime)) ? heard : known;
}

/** What has become of a ride that a cancellation came too late for. */
export const movedOn = (status: RideStatus | undefined): string => {
  switch (status) {
    case "MATCHED": return "Your driver has just accepted. You can still cancel.";
    case "PICKED_UP": return "Too late to cancel: you are in the car.";
    case "COMPLETED": return "Too late to cancel: this ride is over.";
    case "NO_DRIVERS": return "The search was over already.";
    default: return "This ride has moved on.";
  }
};
