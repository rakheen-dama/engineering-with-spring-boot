import type { Heard } from "../app/types.ts";

// Reports of where somebody is in a clip (contracts/positions.md): every 5 s while playing, at each pause, jump and end, and
// when the page is hidden or closed. One Reporter per viewing; the order counts within it. A report that gets no answer
// isn't sent again: the next one says more.

export interface Report {
  viewing: number;
  order: number;
  position: number;
}
export type Moment = "playing" | "pause" | "jump" | "end" | "hidden";

/** What the answers so far say. */
export interface Saving {
  /** Since the first report that failed, until a later one is saved. */
  failing: boolean;
  /** Another device has taken over, and this is where it is. */
  superseded: { position: number } | null;
  savedOrder: number;
}
export const nothingSaved: Saving = { failing: false, superseded: null, savedOrder: 0 };

/** Answers can overtake each other, so each counts by the order of its report. */
export function heard(saving: Saving, order: number, answer: Heard | null): Saving {
  if (saving.superseded) return saving;
  if (answer === null) return order > saving.savedOrder ? { ...saving, failing: true } : saving;
  if (answer.result === "superseded") return { ...saving, failing: false, superseded: { position: answer.position } };
  // "late" also means that a later report of this viewing is safe.
  return order > saving.savedOrder ? { ...saving, failing: false, savedOrder: order } : saving;
}

export const EVERY_MS = 5000;

export class Reporter {
  saving = nothingSaved;
  private order = 0;
  private last: { position: number; failed: boolean } | null = null;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private readonly viewing: number;
  private readonly send: (report: Report, keepalive: boolean) => Promise<Heard>;
  private readonly changed: (saving: Saving) => void;

  constructor(viewing: number, send: (report: Report, keepalive: boolean) => Promise<Heard>, changed: (saving: Saving) => void) {
    this.viewing = viewing;
    this.send = send;
    this.changed = changed;
  }

  /** While it plays; `where` is asked each time. */
  playing(where: () => number) {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => {
      this.report("playing", where());
      this.playing(where);
    }, EVERY_MS);
  }

  stopped() {
    clearTimeout(this.timer);
  }

  report(moment: Moment, position: number) {
    if (this.saving.superseded) return;
    // The end is also a pause, and a closed page was hidden first: the same place isn't reported twice for that.
    if ((moment === "end" || moment === "hidden") && this.last && !this.last.failed && Math.abs(this.last.position - position) < 0.01) return;
    const order = ++this.order;
    const mine = { position, failed: false };
    this.last = mine;
    const told = (answer: Heard | null) => {
      mine.failed = answer === null;
      const now = heard(this.saving, order, answer);
      if (now === this.saving) return;
      this.saving = now;
      if (now.superseded) this.stopped();
      this.changed(now);
    };
    this.send({ viewing: this.viewing, order, position: Math.max(0, Math.round(position * 1000) / 1000) }, moment === "hidden").then(told, () => told(null));
  }
}
