import { slice, type Recording } from "./recording.ts";
import type { Send } from "./send.ts";

const DEADLINE_MS = 2_000;
const SILENCE_MS = 5_000;
const MOST_POINTS = 100;
/** As long as a session lasts: after that nobody reads "no signal" any more. */
const END_MATTERS_MS = 3_600_000;

/**
 * Tells friends where the athlete is (contracts/live.md, "What a phone sends"). Best effort, one update at a time: while one is
 * under way the next waits, and then carries everything since the last one that was answered.
 */
export class LiveSender {
  /** Points in the last update that went through. */
  carried: number | null = null;
  private readonly recording: Recording;
  private readonly send: Send;
  private readonly now: () => number;
  private readonly heard: (ok: boolean) => void;
  /** The server has had all points before this one. */
  private told = 0;
  /** The end went through. */
  private ended = false;
  private pumping: Promise<void> | null = null;
  private due = false;
  private stopped = false;
  private silence: ReturnType<typeof setTimeout> | undefined;

  constructor(recording: Recording, send: Send, now: () => number, heard: (ok: boolean) => void) {
    this.recording = recording;
    this.send = send;
    this.now = now;
    this.heard = heard;
  }

  /** There is a new point, or a button was pressed. */
  changed() {
    this.due = true;
    if (!this.stopped) this.pumping ??= this.pump().finally(() => (this.pumping = null));
  }

  /** The server has the activity. If the end wasn't heard, or this page can't know, it is told once more, and not again. */
  async tellEndAgain() {
    await this.pumping;
    if (!this.ended && this.now() - this.recording.lastAt < END_MATTERS_MS) await this.tell();
  }

  private async pump() {
    while (this.due && !this.stopped) {
      this.due = false;
      clearTimeout(this.silence);
      this.silence = setTimeout(() => this.changed(), SILENCE_MS);
      if (this.recording.state === "FINISHED") {
        this.stopped = true;
        clearTimeout(this.silence);
      }
      await this.tell();
    }
  }

  /** One update, as things are now. */
  private async tell() {
    const { activityId, athleteId, type, state, points } = this.recording;
    const all = points.at.length;
    const from = Math.max(this.told, all - MOST_POINTS);
    const { distanceMeters, movingSeconds } = this.recording.figures(this.now());
    const { status } = await this.send({
      method: "POST", path: `/api/athletes/${athleteId}/live`, as: athleteId, deadlineMs: DEADLINE_MS,
      body: { activityId, type, state, distanceMeters, movingSeconds, points: { seq: Array.from({ length: all - from }, (_, i) => from + i), ...slice(points, from, all) } },
    });
    const ok = status >= 200 && status < 300;
    if (ok) {
      this.told = all;
      this.carried = all - from;
      this.ended = state === "FINISHED";
    }
    this.heard(ok);
  }
}
