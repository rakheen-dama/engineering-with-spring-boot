import type { Page } from "@playwright/test";
import type { Athlete } from "./api.ts";
import { metresBetween, points, type Place, type Point } from "./geo.ts";
import { named } from "./wait.ts";

// Following: what a friend's page asked and was answered, and where its marker was drawn, written down while it happens.

// ── The poll answers ──

export interface Poll {
  at: number;
  status: number;
  code?: string;
  activity?: string;
  state?: string;
  next?: number;
  seq: number[];
  points: Point[];
}

/** What GET …/live answered a page. */
export class Polls {
  readonly answers: Poll[] = [];
  private readonly reading = new Set<Promise<void>>();

  static of(page: Page, athlete: string): Polls {
    const polls = new Polls();
    page.on("response", (response) => {
      if (response.request().method() !== "GET" || new URL(response.url()).pathname !== `/api/athletes/${athlete}/live`) return;
      const at = Date.now();
      const read = response.json().then((body) => void polls.answers.push(asPoll(at, response.status(), body)), () => {}); // given up by the page: it never had this answer
      polls.reading.add(read);
      void read.then(() => polls.reading.delete(read));
    });
    return polls;
  }

  async settled() {
    await Promise.all(this.reading);
    return this.answers;
  }
  since = (from: number) => this.answers.filter((a) => a.at >= from);
}

export const asPoll = (at: number, status: number, body: any): Poll =>
  status === 200 ? { at, status, activity: body.activityId, state: body.state, next: body.next, seq: body.points.seq, points: points(body.points) } : { at, status, code: body?.code, seq: [], points: [] };

/** Every point of the activity is in exactly one answer, from 0 to the last one there is; null if so. */
export function notOnce(answers: Poll[], activity: string): string | null {
  const times = new Map<number, number>();
  for (const seq of answers.filter((a) => a.activity === activity).flatMap((a) => a.seq)) times.set(seq, (times.get(seq) ?? 0) + 1);
  if (!times.size) return "no point came at all";
  const twice = [...times].filter(([, n]) => n > 1).map(([seq, n]) => `${seq} (${n} times)`);
  const missing = Array.from({ length: Math.max(...times.keys()) }, (_, seq) => seq).filter((seq) => !times.has(seq));
  return twice.length || missing.length ? `came more than once: ${twice.join(", ") || "none"}; never came: ${missing.join(", ") || "none"}` : null;
}

/** Those of the places that no answer has brought. */
export const notYet = <P extends Place>(places: P[], answers: Poll[]): P[] => {
  const came = new Set(answers.flatMap((a) => a.points.map((p) => `${p.lat},${p.lon}`)));
  return places.filter((p) => !came.has(`${p.lat},${p.lon}`));
};

/** Somebody who keeps asking, every 2 s, without a page. */
export class Follower {
  readonly answers: Poll[] = [];
  private going = true;
  private readonly work: Promise<void>;

  constructor(who: Athlete, athlete: string, every = 2000) {
    this.work = (async () => {
      while (this.going) {
        const began = Date.now();
        await who.follow(athlete).then(({ status, body }) => this.answers.push(asPoll(Date.now(), status, body)), () => {});
        await named(began + every);
      }
    })();
  }

  async end() {
    this.going = false;
    await this.work;
    return this.answers;
  }
}

// ── The marker ──

export interface Move extends Place {
  at: number;
}

/** Runs in the page before anything of the app: writes down every place the marker gets, and how long the page itself hung. */
export function writeMarkerDown() {
  const own = window as any;
  own.__moves = [] as Move[];
  own.__frames = { last: Date.now(), gaps: [] as { at: number; ms: number }[] };
  const look = () => {
    const marker = document.querySelector('[data-testid="marker"]');
    const [lat, lon] = [marker?.getAttribute("data-lat"), marker?.getAttribute("data-lon")];
    if (!lat || !lon) return;
    const last = own.__moves.at(-1);
    if (!last || last.lat !== Number(lat) || last.lon !== Number(lon)) own.__moves.push({ at: Date.now(), lat: Number(lat), lon: Number(lon) });
  };
  new MutationObserver(look).observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ["data-lat", "data-lon"] });
  const frame = () => {
    const now = Date.now();
    if (now - own.__frames.last > 400) own.__frames.gaps.push({ at: now, ms: now - own.__frames.last });
    own.__frames.last = now;
    requestAnimationFrame(frame);
  };
  requestAnimationFrame(frame);
}

export const movesOf = (page: Page): Promise<Move[]> => page.evaluate(() => (window as any).__moves);
/** Times when the page drew no frame for 0.4 s: then the machine was too busy, or the page hung. */
export const hangs = (page: Page): Promise<{ at: number; ms: number }[]> => page.evaluate(() => (window as any).__frames.gaps);

/** Moves along what was given, so that an earlier activity on the screen doesn't count as moving. */
export const alongside = (moves: Move[], given: Place[], metres = 30) => moves.filter((m) => given.some((g) => metresBetween(m, g) <= metres));

/** When it first moved after a moment: the second place it was at, not the first one. */
export function movedAfter(moves: Move[], from: number): number | null {
  const i = moves.findIndex((m, k) => k > 0 && m.at >= from);
  return i < 0 ? null : moves[i].at;
}

/** The longest time between two moves in a stretch, its ends included. */
export function longestStill(moves: Move[], from: number, to: number): { ms: number; at: number } {
  const times = [from, ...moves.map((m) => m.at).filter((t) => t > from && t < to), to];
  return times.slice(1).reduce((worst, t, i) => (t - times[i] > worst.ms ? { ms: t - times[i], at: times[i] } : worst), { ms: 0, at: from });
}
