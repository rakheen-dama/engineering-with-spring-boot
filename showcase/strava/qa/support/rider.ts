import type { BrowserContext } from "@playwright/test";
import { Course, metresAlong, type Place, type Point } from "./geo.ts";
import { named } from "./wait.ts";

// Somebody on the road with a browser in the pocket: gives it a position every 2 s and remembers each one. What was given while
// recording is the truth that "lost" and "saved" are measured against, not anything the app says.

export interface Fed extends Place {
  at: number; // just before the browser was told
  told: number; // just after
  part: number | null; // which ridden part it belongs to; null: not recording
}
export type Button = "start" | "pause" | "resume" | "finish";
export const BEAT = 2000;
const SPEED = 8;
/** A button is pressed this long after a position: within ACCEPTANCE.md's 0.5 to 0.9 s, with room for a slow click. */
const PRESS = 600;

export class Rider {
  readonly fed: Fed[] = [];
  readonly presses: { button: Button; from: number; to: number }[] = [];
  readonly course: Course;
  private readonly context: Pick<BrowserContext, "setGeolocation">;
  private recording = false;
  private part = -1;
  private standing = true;

  constructor(context: Pick<BrowserContext, "setGeolocation">, course = new Course()) {
    this.context = context;
    this.course = course;
  }

  private get last() {
    return this.fed.at(-1);
  }

  /** The next position, 2 s after the last one: further along, or the same place if a button came in between. */
  private async beat(metres: number) {
    if (this.last) await named(this.last.at + BEAT);
    const { lat, lon } = this.standing ? this.course.place : this.course.go(metres);
    this.standing = false;
    const at = Date.now();
    await this.context.setGeolocation({ latitude: lat, longitude: lon, accuracy: 5 });
    this.fed.push({ lat, lon, at, told: Date.now(), part: this.recording ? this.part : null });
  }

  /** The first position, before the page is opened or a button is pressed. */
  async arrive() {
    this.standing = true;
    await this.beat(0);
  }

  async ride(seconds: number, metresPerSecond = SPEED) {
    for (let t = 0; t < seconds; t += BEAT / 1000) await this.beat((metresPerSecond * BEAT) / 1000);
  }

  /** `seconds` with `metres` between their first and their last position: the first is the place where the button was pressed. */
  async move(seconds: number, metres: number) {
    const steps = seconds / (BEAT / 1000) - 1;
    for (let i = 0; i <= steps; i++) await this.beat(metres / steps);
  }

  /** Rides on until told to stop; `stop` returns once the last position is told. */
  keepRiding() {
    let going = true;
    const road = (async () => {
      while (going) await this.ride(2);
    })();
    road.catch(() => {});
    return async () => {
      going = false;
      await road;
    };
  }

  /** Presses 0.5 to 0.9 s after a position. `act` returns once the page shows that it took the button. */
  async press(button: Button, act: () => Promise<void>) {
    if (!this.last) throw new Error("arrive first");
    const place = this.last.at;
    if (Date.now() > place + 900) await this.beatInPlace();
    const before = this.last!.at;
    await named(before + PRESS);
    const from = Date.now();
    await act();
    const to = Date.now();
    this.presses.push({ button, from, to });
    if (to > before + BEAT - 100) throw new Error(`setup: ${button} was pressed ${from - before} ms after a position and took ${to - from} ms. The next position would have come meanwhile: too slow for what ACCEPTANCE.md describes`);
    this.recording = button === "start" || button === "resume";
    if (this.recording) this.part++;
    this.standing = true; // the position after it is the same place
  }

  private async beatInPlace() {
    this.standing = true;
    await this.beat(0);
  }

  /** What was given while recording. */
  get recorded(): Fed[] {
    return this.fed.filter((f) => f.part !== null);
  }

  /** Metres of the ridden parts; what lies between them isn't in it. */
  get metres(): number {
    return Array.from({ length: this.part + 1 }, (_, part) => metresAlong(this.fed.filter((f) => f.part === part))).reduce((a, b) => a + b, 0);
  }
}

export interface Comparison {
  missing: Fed[];
  /** In the copy, but never given while recording. */
  invented: Point[];
  outOfOrder: boolean;
}

/**
 * A copy (the server's, or the journal's) against what was given. The same place, and a time between telling the browser and
 * its answer: the app writes down the position's own time. A place may be given twice, so each point answers for one.
 */
export function compare(copy: Point[], given: Fed[], slack = 250): Comparison {
  const open = [...given];
  const invented = copy.filter((p) => {
    const i = open.findIndex((f) => f.lat === p.lat && f.lon === p.lon && p.at >= f.at - slack && p.at <= f.told + slack);
    if (i >= 0) open.splice(i, 1);
    return i < 0;
  });
  return { missing: open, invented, outOfOrder: copy.some((p, i) => i > 0 && p.at <= copy[i - 1].at) };
}

/** For an error message: what is wrong with a copy that should be whole; null if nothing is. */
export function lost(copy: Point[], given: Fed[]): string | null {
  const { missing, invented, outOfOrder } = compare(copy, given);
  if (!missing.length && !invented.length && !outOfOrder) return null;
  const when = (t: number) => new Date(t).toISOString().slice(11, 22);
  return `${copy.length} points for ${given.length} given: lost ${missing.map((m) => `#${given.indexOf(m)} (${when(m.at)})`).join(", ") || "none"}; never given ${invented.map((p) => `${p.lat},${p.lon} (${when(p.at)})`).join(", ") || "none"}${outOfOrder ? "; out of order" : ""}`;
}

/** J2: after a kill at most the last 5 may be missing, and none that is older than 10 s before it. */
export function lostInCrash(copy: Point[], given: Fed[], killed: number): string | null {
  const { missing, invented, outOfOrder } = compare(copy, given);
  const tail = given.slice(given.length - missing.length);
  if (missing.length > 5) return `${missing.length} positions are missing, not at most 5`;
  if (missing.some((m) => !tail.includes(m))) return "a position is missing that isn't one of the last";
  const oldest = missing.find((m) => m.at < killed - 10_000);
  if (oldest) return `one is missing from ${((killed - oldest.at) / 1000).toFixed(1)} s before the kill`;
  return invented.length || outOfOrder ? lost(copy, given) : null;
}

/**
 * J2: a copy of a ride that went on after a crash, from what was `found` in the journal then: all of that, then everything given `since`. In between
 * one more point is right: a browser that is asked to watch reports where it is once more, so the last position given before the kill comes back, with
 * its own time, if the crash had cost it.
 */
export function goneOn(copy: Point[], found: Point[], given: Fed[], killed: number, since: Fed[]): string | null {
  const gone = found.findIndex((p, i) => p.lat !== copy[i]?.lat || p.lon !== copy[i]?.lon || p.at !== copy[i]?.at);
  if (gone >= 0) return `#${gone} of what was found after the crash isn't there any more`;
  const rest = copy.slice(found.length);
  const last = given.at(-1)!;
  const back = rest.length > 0 && compare(found, given).missing.includes(last) && compare(rest.slice(0, 1), [last]).missing.length === 0 ? 1 : 0;
  return lostInCrash(found, given, killed) ?? lost(rest.slice(back), since);
}
