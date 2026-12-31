import { useSyncExternalStore } from "react";
import type { Snapshot } from "../phone/phone";
import type { Command, Told } from "../phone/worker";
import { log } from "./api";
import { forgetDuty, keepDuty, keptDuty } from "./keep";

// The page's end of each driver's phone. The phones outlive the screens: one that is going off duty finishes that after
// somebody else was chosen.

export interface Heard extends Snapshot {
  /** performance.now() when it was heard: what is left is counted from here. */
  at: number;
}

const START: Heard = {
  duty: "off", refusal: null, goingOff: false, place: null, pings: 0, shiftMs: 0, heard: false, notAnswering: null, offer: null, offerLeftMs: 0, ride: null, restingUntil: null, restLeftMs: 0, facts: [], news: null, doing: null, failure: null, idle: true, at: 0,
};

export class PhoneLine {
  heard = START;
  private readonly driver: string;
  private readonly worker: Worker;
  private readonly listeners = new Set<() => void>();
  private left = false;
  /** Off duty was pressed: what was told before the phone heard that isn't kept any more. */
  private wantsOff = false;

  constructor(driver: string) {
    this.driver = driver;
    this.worker = new Worker(new URL("../phone/worker.ts", import.meta.url), { type: "module", name: `phone of ${driver}` });
    this.worker.onmessage = ({ data }: MessageEvent<Told>) => ("call" in data ? this.left || log(data.call) : this.hear(data.snapshot));
    this.worker.onerror = () => this.set({ ...START, duty: "refused", refusal: "The phone can't run in this browser. Reload the page to try again.", at: performance.now() });
    this.send({ do: "begin", driver });
  }

  send = (command: Command) => this.worker.postMessage(command);

  onDuty(place: { lat: number; lng: number }) {
    this.wantsOff = false;
    this.send({ do: "on-duty", place, pressed: true });
  }

  offDuty = () => {
    this.wantsOff = true;
    forgetDuty(this.driver);
    this.send({ do: "off-duty" });
  };

  private hear(snapshot: Snapshot) {
    const before = this.heard;
    const { duty, place, ride } = snapshot;
    if (ride) this.wantsOff = false; // an acceptance that was under way has won: nobody goes off duty during a ride
    if ((duty === "on" || duty === "not-found") && place && !this.wantsOff) keepDuty(this.driver, place);
    if (duty === "refused") forgetDuty(this.driver);
    // The page was opened again, or the other tab is gone: on duty where it was, without a press.
    const free = duty === "off" && (before === START || before.duty === "elsewhere");
    const again = free && !this.left ? keptDuty(this.driver) : null;
    this.set({ ...snapshot, at: performance.now() });
    if (again) this.send({ do: "on-duty", place: again, pressed: false });
    if (this.left && (snapshot.idle || ride)) this.end();
  }

  private set(heard: Heard) {
    this.heard = heard;
    this.listeners.forEach((l) => l());
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };

  /** Somebody else was chosen. During a ride the phone just stops, and goes on when this driver is chosen again. */
  leave() {
    if (this.heard.ride || this.heard.idle || this.heard.duty === "elsewhere") return this.end();
    this.left = true;
    if (this.heard.duty !== "off") this.offDuty();
  }

  back() {
    this.left = false;
  }

  private end() {
    this.worker.terminate();
    lines.delete(this.driver);
  }
}

const lines = new Map<string, PhoneLine>();

export function phoneOf(driver: string): PhoneLine {
  let line = lines.get(driver);
  if (!line) lines.set(driver, (line = new PhoneLine(driver)));
  line.back();
  return line;
}
export const leavePhone = (driver: string) => lines.get(driver)?.leave();

export const usePhone = (line: PhoneLine): Heard => useSyncExternalStore(line.subscribe, () => line.heard);
