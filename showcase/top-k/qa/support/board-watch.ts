import { setTimeout as sleep } from "node:timers/promises";
import { askBoard, type BoardAnswer } from "./api.ts";
import { ZONE } from "./env.ts";
import { stateOf, WINDOWS, windowAt, type State, type Window } from "./times.ts";
import { inOrder, totalIsOff, type Counted } from "./truth.ts";

// Somebody who looks at all four boards twice a second for as long as a journey lasts. A publication goes out every 2 s, so nothing is missed:
// "the first snapshot that ..." is the first one here.

export interface Seen {
  window: Window;
  /** When it was asked for and when the answer was there, by this machine's clock. */
  sent: number;
  got: number;
  status: number;
  code?: string;
  revision: number;
  computedAt: number;
  countedUpTo: number;
  serverTime: number;
  state: State;
  start: number;
  end: number;
  loans: number;
  incomplete: boolean;
  rows: Counted[];
  /** What is wrong with this answer by itself. */
  wrong: string[];
}

const time = (text: string | null, none: number) => (text === null ? none : Date.parse(text));

/** What anybody can see is wrong with an answer, without knowing which loans there were. */
export function faults(window: Window, b: BoardAnswer): string[] {
  const wrong: string[] = [];
  const [server, computed, counted] = [b.serverTime, b.computedAt, b.countedUpTo].map((t) => Date.parse(t));
  if (b.window !== window) wrong.push(`it is ${b.window}`);
  if (b.zone !== ZONE) wrong.push(`its zone is ${b.zone}, not ${ZONE}`);
  if (b.state !== stateOf(server, computed, counted)) wrong.push(`it says ${b.state} at ${b.serverTime}, computed ${b.computedAt}, counted up to ${b.countedUpTo}`);
  if (counted > computed) wrong.push(`counted up to ${b.countedUpTo}, later than it was computed (${b.computedAt})`);
  const right = windowAt(window, computed);
  if (time(b.start, -Infinity) !== right.start || time(b.end, Infinity) !== right.end) wrong.push(`it goes from ${b.start} to ${b.end}, computed at ${b.computedAt}`);
  if (b.titles.length > 1000 || new Set(b.titles.map((t) => t.titleId)).size !== b.titles.length) wrong.push("a title is there twice, or there are more than 1,000");
  if (totalIsOff(b.loans, b.titles.map((t) => t.loans))) wrong.push(`${b.loans} loans in all, and its ${b.titles.length} rows have ${b.titles.reduce((n, t) => n + t.loans, 0)}`);
  b.titles.forEach((t, i) => {
    if (t.rank !== i + 1 || t.loans < 1) wrong.push(`row ${i + 1} is ${t.titleId} with rank ${t.rank} and ${t.loans} loans`);
    const above = b.titles[i - 1];
    if (above && inOrder([above.titleId, above.loans], [t.titleId, t.loans]) >= 0) wrong.push(`${above.titleId} (${above.loans}) is above ${t.titleId} (${t.loans})`);
  });
  return wrong.slice(0, 5);
}

/** What changed from one answer to the next that never may: the board going back, or one revision telling two stories. */
export function wentBack(before: Seen, now: Seen): string[] {
  const wrong: string[] = [];
  const step = `${now.window}: revision ${before.revision} -> ${now.revision}`;
  if (now.revision < before.revision) wrong.push(`${step}, the revision fell`);
  if (now.revision >= before.revision && now.countedUpTo < before.countedUpTo) wrong.push(`${step}, "counted up to" went back by ${before.countedUpTo - now.countedUpTo} ms`);
  if (now.revision === before.revision && (now.loans !== before.loans || now.countedUpTo !== before.countedUpTo || JSON.stringify(now.rows) !== JSON.stringify(before.rows))) wrong.push(`${step}, and other figures`);
  return wrong;
}

export class BoardWatch {
  readonly seen: Seen[] = [];
  /** The board never goes back in time, and never says of itself what isn't so. Of every answer of the journey. */
  readonly problems: string[] = [];
  private on = true;
  private readonly loops: Promise<void>[];

  constructor(every = 500) {
    this.loops = WINDOWS.map((w, i) => this.look(w, every, (i * every) / WINDOWS.length));
  }
  async stop() {
    this.on = false;
    await Promise.all(this.loops);
  }

  private async look(window: Window, every: number, offset: number) {
    await sleep(offset);
    let last: Seen | undefined;
    while (this.on) {
      const answer = await askBoard(window);
      const now = read(window, answer.status, answer.sent, answer.got, answer.body, answer.code);
      if (now.status === 200) {
        for (const w of [...now.wrong.map((w) => `${window}, revision ${now.revision}: ${w}`), ...(last ? wentBack(last, now) : [])]) if (this.problems.length < 20) this.problems.push(w);
        if (last?.revision === now.revision) now.rows = last.rows; // kept once
        last = now;
      }
      this.seen.push(now);
      await sleep(Math.max(20, answer.sent + every - Date.now()));
    }
  }

  since = (at: number, window?: Window) => this.seen.filter((s) => s.sent >= at && (!window || s.window === window));

  /** Every answer from a moment on, until one of them does; which must be there by then. */
  async until(deadline: number, what: string, is: (s: Seen) => boolean, { window, from = 0 }: { window?: Window; from?: number } = {}): Promise<Seen> {
    let next = 0;
    for (;;) {
      const over = Date.now() > deadline;
      for (; next < this.seen.length; next++) {
        const s = this.seen[next];
        if (s.sent >= from && s.got <= deadline && s.status === 200 && (!window || s.window === window) && is(s)) return s;
      }
      if (over) throw new Error(`not in time: ${what}; ${this.latest(window)}`);
      await sleep(50);
    }
  }
  private latest(window?: Window) {
    const s = this.seen.findLast((s) => !window || s.window === window);
    if (!s) return "no answer yet";
    const at = (t: number) => new Date(t).toISOString().slice(11, 23);
    return s.status === 200 ? `the last answer (${at(s.got)}): ${s.window} ${s.state}, revision ${s.revision}, counted up to ${at(s.countedUpTo)}` : `the last answer (${at(s.got)}): ${s.window} ${s.status} ${s.code}`;
  }

  /** ACCEPTANCE.md's "counted": of each window the first snapshot whose countedUpTo is later than the last 202's acceptedAt. Compare once, with these. */
  async counted(acceptedAt: number, deadline: number, what = "counted"): Promise<Seen[]> {
    return Promise.all(WINDOWS.map((window) => this.until(deadline, `${what}: ${window} with a countedUpTo after ${new Date(acceptedAt).toISOString()}`, (s) => s.countedUpTo > acceptedAt, { window })));
  }
}

function read(window: Window, status: number, sent: number, got: number, b: BoardAnswer | null, code?: string): Seen {
  const nothing = { revision: 0, computedAt: 0, countedUpTo: 0, serverTime: 0, state: "stopped" as State, start: 0, end: 0, loans: 0, incomplete: false, rows: [], wrong: [] };
  if (status !== 200 || !Array.isArray(b?.titles)) return { window, sent, got, status: status === 200 ? -1 : status, code, ...nothing };
  return {
    window, sent, got, status, revision: b.revision, computedAt: Date.parse(b.computedAt), countedUpTo: Date.parse(b.countedUpTo), serverTime: Date.parse(b.serverTime), state: b.state,
    start: time(b.start, -Infinity), end: time(b.end, Infinity), loans: b.loans, incomplete: b.incomplete, rows: b.titles.map((t) => [t.titleId, t.loans]), wrong: faults(window, b),
  };
}
export const seenFrom = (window: Window, b: BoardAnswer): Seen => read(window, 200, Date.now(), Date.now(), b);
