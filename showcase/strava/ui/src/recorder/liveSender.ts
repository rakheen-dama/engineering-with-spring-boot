import { slice, type Recording } from "./recording.ts";
import type { Send } from "./send.ts";

const DEADLINE_MS = 2_000;
const SILENCE_MS = 5_000;
const MOST_POINTS = 100;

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
  private busy = false;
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
    void this.pump();
  }

  private async pump() {
    if (this.busy || this.stopped) return;
    this.busy = true;
    while (this.due && !this.stopped) {
      this.due = false;
      clearTimeout(this.silence);
      this.silence = setTimeout(() => this.changed(), SILENCE_MS);
      const { activityId, athleteId, type, state, points } = this.recording;
      const all = points.at.length;
      const from = Math.max(this.told, all - MOST_POINTS);
      const { distanceMeters, movingSeconds } = this.recording.figures(this.now());
      const last = state === "FINISHED";
      if (last) {
        this.stopped = true;
        clearTimeout(this.silence);
      }
      const { status } = await this.send({
        method: "POST", path: `/api/athletes/${athleteId}/live`, as: athleteId, deadlineMs: DEADLINE_MS,
        body: { activityId, type, state, distanceMeters, movingSeconds, points: { seq: Array.from({ length: all - from }, (_, i) => from + i), ...slice(points, from, all) } },
      });
      const ok = status >= 200 && status < 300;
      if (ok) {
        this.told = all;
        this.carried = all - from;
      }
      this.heard(ok);
    }
    this.busy = false;
  }
}
