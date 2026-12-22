import { activityIdAt } from "./activityId.ts";
import { metresBetween, sums, timed, type Figures } from "./figures.ts";
import { iso, noPoints, type ActivityType, type Entry, type Points, type Position, type State, type StateChange, type Stored } from "./types.ts";

export const MOST_POINTS = 50_000;
export const MOST_STATES = 1_000;
const CLOSEST_MS = 1_000;

/** Six decimals, 11 cm: before anything else, so that the phone and the server compute the same distance. */
export const sixDecimals = (degrees: number) => Math.round(degrees * 1e6) / 1e6;

export class Unreadable extends Error {}

/**
 * One activity as this phone has it: the points and the button presses, in the order of time whatever the clock does, and
 * the figures kept up with them. Nothing here knows where it is written down.
 */
export class Recording {
  readonly activityId: string;
  readonly athleteId: string;
  readonly type: ActivityType;
  readonly share: boolean;
  readonly points: Points = noPoints();
  readonly states: StateChange[] = [];
  private changedAt = 0;
  private metres = 0;
  /** Of the parts that are over. */
  private movedMs = 0;
  /** The next point joins the last one: both are in the same part. */
  private joins = false;

  constructor(about: Pick<Stored, "activityId" | "athleteId" | "type" | "share">) {
    this.activityId = about.activityId;
    this.athleteId = about.athleteId;
    this.type = about.type;
    this.share = about.share;
  }

  static start(athleteId: string, type: ActivityType, share: boolean, now: number): Recording {
    const started = Math.trunc(now);
    const recording = new Recording({ activityId: activityIdAt(started), athleteId, type, share });
    recording.press("STARTED", started);
    return recording;
  }

  /** From the journal, in the state it had. */
  static from(stored: Stored, entries: Entry[]): Recording {
    const recording = new Recording(stored);
    const { points, states } = recording;
    for (const entry of entries) {
      if (!Array.isArray(entry?.states) || !Array.isArray(entry.points?.lat) || !Array.isArray(entry.points.lon) || !Array.isArray(entry.points.at)) throw new Unreadable();
      states.push(...entry.states);
      for (let i = 0; i < Math.max(entry.points.lat.length, entry.points.lon.length, entry.points.at.length); i++) {
        points.lat.push(entry.points.lat[i]);
        points.lon.push(entry.points.lon[i]);
        points.at.push(entry.points.at[i]);
      }
    }
    const changes = timed(states);
    const ordered = changes.every((c, i) => Number.isFinite(c.at) && (i === 0 ? c.state === "STARTED" : c.at >= changes[i - 1].at && c.state !== changes[i - 1].state && changes[i - 1].state !== "COMPLETE"));
    const whole = points.at.every((at, i) => Number.isSafeInteger(at) && Number.isFinite(points.lat[i]) && Number.isFinite(points.lon[i]) && (i === 0 || at > points.at[i - 1]));
    if (!changes.length || !ordered || !whole || (stored.status !== "recording") !== (changes.at(-1)!.state === "COMPLETE")) throw new Unreadable();
    recording.changedAt = changes.at(-1)!.at;
    const { metres, movingMs, joins } = sums(changes, points, recording.changedAt);
    recording.metres = metres;
    recording.movedMs = movingMs;
    recording.joins = joins;
    if (recording.state === "RECORDING") {
      // The part that is still open has points after its beginning.
      const open = sums(changes, points, Infinity);
      recording.metres = open.metres;
      recording.joins = open.joins;
    }
    return recording;
  }

  get state(): "RECORDING" | "PAUSED" | "FINISHED" {
    const last = this.states.at(-1)!.state;
    return last === "STARTED" ? "RECORDING" : last === "PAUSED" ? "PAUSED" : "FINISHED";
  }

  /** The time of the last entry: nothing is ever recorded before it. */
  get lastAt(): number {
    return Math.max(this.changedAt, this.points.at.at(-1) ?? 0);
  }

  /** Nothing more fits, but its end. */
  get full(): boolean {
    return this.points.at.length >= MOST_POINTS || this.states.length >= MOST_STATES - 1;
  }

  /** False: dropped (contracts/recording.md, "The recorder"). */
  take(position: Position): boolean {
    const at = Math.trunc(position.at);
    const last = this.points.at.length - 1;
    if (this.state !== "RECORDING" || this.points.at.length >= MOST_POINTS || !(at >= this.changedAt) || (last >= 0 && at - this.points.at[last] < CLOSEST_MS)) return false;
    const lat = sixDecimals(position.lat);
    const lon = sixDecimals(position.lon);
    if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) return false;
    if (this.joins) this.metres += metresBetween(this.points.lat[last], this.points.lon[last], lat, lon);
    this.joins = true;
    this.points.lat.push(lat);
    this.points.lon.push(lon);
    this.points.at.push(at);
    return true;
  }

  /** False: the button means nothing now. */
  press(button: State, now: number): boolean {
    const state = this.states.length ? this.state : null;
    if (button === "STARTED" ? state === "RECORDING" || state === "FINISHED" : button === "PAUSED" ? state !== "RECORDING" : state === null || state === "FINISHED") return false;
    if (button !== "COMPLETE" && this.full) return false;
    const at = Math.max(Math.trunc(now), this.lastAt);
    if (state === "RECORDING") this.movedMs += at - this.changedAt;
    this.states.push({ state: button, at: iso(at) });
    this.changedAt = at;
    this.joins = false;
    return true;
  }

  figures(now: number): Figures {
    const until = this.state === "FINISHED" ? this.changedAt : Math.max(now, this.lastAt);
    const moving = this.movedMs + (this.state === "RECORDING" ? until - this.changedAt : 0);
    return { distanceMeters: Math.round(this.metres), movingSeconds: Math.floor(moving / 1000), elapsedSeconds: Math.floor((until - Date.parse(this.states[0].at)) / 1000) };
  }

  /** What was added since so many states and points. */
  since(states: number, points: number): Entry {
    return { activityId: this.activityId, states: this.states.slice(states), points: slice(this.points, points) };
  }
}

export const slice = (points: Points, from: number, to?: number): Points => ({ lat: points.lat.slice(from, to), lon: points.lon.slice(from, to), at: points.at.slice(from, to) });
