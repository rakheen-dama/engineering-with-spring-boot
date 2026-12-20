import { Gone, type Journal } from "./journal.ts";
import type { Recording } from "./recording.ts";
import type { Refusal, Stored } from "./types.ts";

const AGAIN_MS = 5_000;

/**
 * This page's whole copy of one recording, and how much of it is in the journal. When the journal fails (full, broken, or
 * cleared under us) this is the only whole copy there is, so it is kept until the server has the activity.
 */
export class Copy {
  readonly recording: Recording;
  refusal: Refusal | null = null;
  /** The last write failed: what the journal lacks is in this page's memory only. */
  failing = false;
  /** When the last write began, and the last one that went well. By `ticks()`. */
  lastWrite: number;
  writtenAt: number | null;
  private readonly journal: Journal;
  private readonly ticks: () => number;
  private readonly changed: () => void;
  /** As the journal has it; null: not at all. */
  private there: Stored["status"] | null;
  private written = { states: 0, points: 0 };
  private writing: Promise<unknown> = Promise.resolve();
  private again: ReturnType<typeof setTimeout> | undefined;
  private closed = false;

  constructor(recording: Recording, fromJournal: boolean, journal: Journal, ticks: () => number, changed: () => void) {
    this.recording = recording;
    this.journal = journal;
    this.ticks = ticks;
    this.changed = changed;
    this.there = fromJournal ? "recording" : null;
    if (fromJournal) this.written = { states: recording.states.length, points: recording.points.at.length };
    this.lastWrite = ticks();
    this.writtenAt = fromJournal ? this.lastWrite : null;
  }

  /** Everything that isn't there yet. One write at a time; what comes meanwhile goes with the next. False: it failed, and is tried again. */
  write(): Promise<boolean> {
    const done = this.writing.then(() => this.catchUp());
    this.writing = done;
    return done;
  }

  /** The server has it, or it never started: nothing more is written. Settles once nothing is under way. */
  async close() {
    this.closed = true;
    clearTimeout(this.again);
    await this.writing;
  }

  private async catchUp(): Promise<boolean> {
    clearTimeout(this.again); // one pending try at most
    while (!this.closed) {
      const { recording, refusal } = this;
      const { activityId, athleteId, type, share, states, points } = recording;
      const wanted = refusal ? "refused" : recording.state === "FINISHED" ? "finished" : "recording";
      const upTo = { states: states.length, points: points.at.length };
      const more = upTo.states > this.written.states || upTo.points > this.written.points;
      if (!more && this.there === wanted) break;
      const entry = recording.since(this.written.states, this.written.points);
      let now: Stored["status"] = wanted;
      this.lastWrite = this.ticks();
      try {
        if (this.there === null) await this.journal.start({ activityId, athleteId, type, share, status: wanted, refusal }, entry);
        else if (wanted === "recording") await this.journal.append(entry);
        else if (this.there === "recording") {
          await this.journal.finish(entry);
          now = "finished";
        } else await this.journal.refuse(activityId, refusal!);
      } catch (e) {
        if (e instanceof Gone && this.there !== null) {
          this.there = null; // the site's data was cleared: all of it once more
          this.written = { states: 0, points: 0 };
          continue;
        }
        this.failing = true;
        if (!this.closed) this.again = setTimeout(() => void this.write(), AGAIN_MS);
        this.changed();
        return false;
      }
      this.there = now;
      this.written = upTo;
      this.writtenAt = this.lastWrite;
      if (wanted === "recording") break;
    }
    this.failing = false;
    this.changed();
    return true;
  }
}
