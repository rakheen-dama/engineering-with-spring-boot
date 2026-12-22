import { sixDecimals } from "./recording.ts";
import type { ActivityType, Position } from "./types.ts";

/** Why there is no position at the moment. Always passing: the recorder goes on. */
export type NoPosition = "none" | "not-allowed" | /** They come, with a time before the last entry, and don't count. */ "behind";

export interface Source {
  stop(): void;
  /** The athlete goes on, or stands still. */
  moving(on: boolean): void;
}

export type Watch = (position: (p: Position) => void, trouble: (why: NoPosition) => void) => Source;

const NOT_ALLOWED = 1;
/** So long without a word, and the watch is taken for dead. */
const SILENT_MS = 30_000;

export const geolocation: Watch = (position, trouble) => {
  let id: number | undefined;
  let gone = false;
  let permission: PermissionStatus | undefined;
  let silence: ReturnType<typeof setTimeout> | undefined;
  const heard = () => {
    clearTimeout(silence);
    silence = setTimeout(watch, SILENT_MS);
  };
  const watch = () => {
    if (gone) return;
    if (id !== undefined) navigator.geolocation.clearWatch(id);
    heard();
    id = navigator.geolocation.watchPosition(
      ({ coords, timestamp }) => {
        heard();
        position({ lat: coords.latitude, lon: coords.longitude, at: timestamp });
      },
      (error) => {
        if (error.code === NOT_ALLOWED) clearTimeout(silence); // watching anew would only ask the athlete again
        trouble(error.code === NOT_ALLOWED ? "not-allowed" : "none");
      },
      { enableHighAccuracy: true, maximumAge: 0 },
    );
  };
  // A watch that was refused is over, and some phones end one in the background without a word.
  const shown = () => !document.hidden && watch();
  if (!("geolocation" in navigator)) trouble("none");
  else {
    watch();
    document.addEventListener("visibilitychange", shown);
    navigator.permissions?.query({ name: "geolocation" }).then((status) => {
      if (gone) return;
      permission = status;
      status.onchange = watch;
    }, () => {});
  }
  return {
    stop() {
      gone = true;
      clearTimeout(silence);
      if (id !== undefined) navigator.geolocation.clearWatch(id);
      if (permission) permission.onchange = null;
      document.removeEventListener("visibilitychange", shown);
    },
    moving() {},
  };
};

const EVERY_MS = 2_000;
/** Longer asleep than this, and it goes on from where it is instead of catching up. */
const MOST_BEHIND_MS = 5 * 60_000;
const METRES_PER_DEGREE = 111_195;

/** Where the simulated courses begin, as the companions' do. */
export const STARTS: Record<string, { lat: number; lon: number }> = {
  GB: { lat: 54.601346, lon: -3.134706 }, NO: { lat: 60.391263, lon: 5.322054 }, ZA: { lat: -33.918861, lon: 18.4233 }, KE: { lat: 0.670316, lon: 35.508067 },
};

/** A steady speed along a winding way. It stands at `at()` until `go` is called. */
export function course(start: { lat: number; lon: number }, random: () => number = Math.random) {
  let { lat, lon } = start;
  let heading = random() * 2 * Math.PI;
  let bend = 0;
  return {
    at: () => ({ lat: sixDecimals(lat), lon: sixDecimals(lon) }),
    go(metres: number) {
      bend = 0.92 * bend + (random() - 0.5) * 0.12;
      heading += bend;
      lat += (Math.cos(heading) * metres) / METRES_PER_DEGREE;
      lon += (Math.sin(heading) * metres) / (METRES_PER_DEGREE * Math.max(0.01, Math.cos((lat * Math.PI) / 180)));
    },
  };
}

/** A position every 2 s, also for the time in which a hidden tab's timers were held back. */
export const simulated = (type: ActivityType, start: { lat: number; lon: number }, moving = true, now: () => number = Date.now): Watch => (position) => {
  const way = course(start);
  const metres = (type === "RIDE" ? 8 : 3) * (EVERY_MS / 1000);
  let on = moving;
  let last = now();
  const report = () => position({ ...way.at(), at: last });
  const catchUp = () => {
    const time = now();
    if (time - last > MOST_BEHIND_MS || last - time > EVERY_MS) {
      last = time; // asleep, or the clock was set back
      return report();
    }
    while (last + EVERY_MS <= time) {
      last += EVERY_MS;
      if (on) way.go(metres);
      report();
    }
  };
  const timer = setInterval(catchUp, 500);
  // Not before whoever asked has the source in their hands.
  queueMicrotask(report);
  return {
    stop: () => clearInterval(timer),
    moving(next) {
      catchUp();
      if (next && !on) {
        last = now();
        report();
      }
      on = next;
    },
  };
};
