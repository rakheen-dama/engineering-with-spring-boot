import { ApiError } from "../logic/apiError.ts";
import { Playback, type Place } from "./playback.ts";

export const SILENT_MS = 10_000;
export const noSignal = (silentMs: number, state: string) => silentMs > SILENT_MS && state !== "FINISHED";

/** The API's LiveView. */
export interface LiveView {
  activityId: string;
  type: "RUN" | "RIDE";
  state: "RECORDING" | "PAUSED" | "FINISHED";
  distanceMeters: number;
  movingSeconds: number;
  points: { seq: number[]; lat: number[]; lon: number[]; at: number[] };
  next: number;
  heardAt: string;
  serverTime: string;
}

export type FollowState = LiveView["state"] | "no-signal" | "not-out" | "unavailable" | "asking";

/** What a friend's screen knows: the cursor, the server's clock, and the way so far (contracts/live.md). */
export class Follower {
  state: FollowState = "asking";
  view: LiveView | null = null;
  playback = new Playback();
  /** In the last answer. */
  brought: number | null = null;
  private heardTicks = 0;
  private readonly ticks: () => number;

  constructor(ticks: () => number) {
    this.ticks = ticks;
  }

  path(athleteId: string): string {
    const { view } = this;
    return `/api/athletes/${athleteId}/live${view ? `?activity=${view.activityId}&since=${view.next}` : ""}`;
  }

  answered(view: LiveView) {
    if (view.activityId !== this.view?.activityId) this.playback = new Playback();
    this.view = view;
    this.heardTicks = this.ticks();
    this.brought = view.points.at.length;
    this.playback.receive(view.points.lat, view.points.lon, view.points.at);
    this.state = noSignal(Date.parse(view.serverTime) - Date.parse(view.heardAt), view.state) ? "no-signal" : view.state;
  }

  failed(error: unknown) {
    this.brought = null;
    if (error instanceof ApiError && error.status === 404) {
      // Not out, or not a friend any more: what was seen goes with it.
      this.state = "not-out";
      this.view = null;
      this.playback = new Playback();
    } else this.state = "unavailable"; // what is on the screen stays, and so does the cursor
  }

  /** Where to draw the marker now: a viewer's wrong clock does no harm. */
  place(): Place | null {
    return this.view && this.playback.at(Date.parse(this.view.serverTime) + this.ticks() - this.heardTicks);
  }
}
