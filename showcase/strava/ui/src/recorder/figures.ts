import type { Points, StateChange } from "./types.ts";

// Distance and time of an activity (contracts/recording.md, "Figures"): the same sums as activity-service makes.

const EARTH_RADIUS_M = 6_371_008.8;
const radians = (degrees: number) => degrees * 0.017453292519943295;
const squared = (x: number) => x * x;

export function metresBetween(lat1: number, lon1: number, lat2: number, lon2: number): number {
  const a = squared(Math.sin(radians(lat2 - lat1) / 2)) + Math.cos(radians(lat1)) * Math.cos(radians(lat2)) * squared(Math.sin(radians(lon2 - lon1) / 2));
  return 2 * EARTH_RADIUS_M * Math.asin(Math.sqrt(a));
}

export interface Figures { distanceMeters: number; movingSeconds: number; elapsedSeconds: number }

export interface Sums {
  /** Not rounded. */
  metres: number;
  movingMs: number;
  /** The last point is in a part that is still open: the next point joins it. */
  joins: boolean;
}

/** `until`: the end, or now. Milliseconds. */
export function sums(states: { state: string; at: number }[], points: Points, until: number): Sums {
  let metres = 0;
  let movingMs = 0;
  let joins = false;
  let next = 0;
  for (let s = 0; s < states.length; s++) {
    if (states[s].state !== "STARTED") continue;
    const from = states[s].at;
    const to = s + 1 < states.length ? states[s + 1].at : until;
    movingMs += to - from;
    let previous = -1;
    for (; next < points.at.length && points.at[next] <= to; next++) {
      if (points.at[next] < from) continue; // recorded during the pause
      if (previous >= 0) metres += metresBetween(points.lat[previous], points.lon[previous], points.lat[next], points.lon[next]);
      previous = next;
    }
    joins = s === states.length - 1 && previous >= 0;
  }
  return { metres, movingMs, joins };
}

export const timed = (states: StateChange[]) => states.map((s) => ({ state: s.state, at: Date.parse(s.at) }));

export function figures(states: StateChange[], points: Points, until: number): Figures {
  const changes = timed(states);
  const { metres, movingMs } = sums(changes, points, until);
  return { distanceMeters: Math.round(metres), movingSeconds: Math.floor(movingMs / 1000), elapsedSeconds: Math.floor((until - changes[0].at) / 1000) };
}
