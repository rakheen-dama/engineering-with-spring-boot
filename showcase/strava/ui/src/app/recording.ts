import { useEffect, useState, useSyncExternalStore } from "react";
import { BrowserJournal } from "../recorder/journal";
import { geolocation, simulated, STARTS } from "../recorder/positions";
import { Recorder } from "../recorder/recorder";
import { send } from "./api";
import { keep, kept } from "./keep";
import type { Athlete, Items } from "./types";

// The recorder in this browser: one for the page, whoever is chosen at the top and whatever is on the screen.

const LOCK = "fellmark-recorder";

/** Held until the tab is gone, however it goes. */
function lock(mine: () => void, elsewhere: () => void) {
  if (!navigator.locks) return elsewhere();
  const hold = () => {
    mine();
    return new Promise<void>(() => {});
  };
  void navigator.locks.request(LOCK, { ifAvailable: true }, (now) => {
    if (now) return hold();
    elsewhere();
    void navigator.locks.request(LOCK, hold);
  });
}

export const simulates = () => kept<boolean>("simulate") === true;
export const setSimulates = (on: boolean) => keep("simulate", on);

export const recorder = new Recorder({
  journal: new BrowserJournal(), send, lock, now: () => Date.now(), ticks: () => performance.now(),
  watch: (recording) => {
    if (!simulates()) return geolocation;
    const { lat, lon } = recording.points;
    const country = kept<Items<Athlete>>("people")?.items.find((p) => p.athleteId === recording.athleteId)?.country;
    // After a crash the course goes on from where it was.
    return simulated(recording.type, lat.length ? { lat: lat.at(-1)!, lon: lon.at(-1)! } : (STARTS[country ?? "GB"] ?? STARTS.GB), recording.state === "RECORDING");
  },
});

window.addEventListener("online", () => recorder.wake());
document.addEventListener("visibilitychange", () => !document.hidden && recorder.wake());

export const useRecorder = () => useSyncExternalStore(recorder.subscribe, () => recorder.snapshot);

/** Redraws this part of the page every so often. What it shows is computed from times, never by counting these. */
export function useTicking(ms: number, on = true) {
  const [, tick] = useState(0);
  useEffect(() => {
    if (!on) return;
    const timer = setInterval(() => tick((n) => n + 1), ms);
    return () => clearInterval(timer);
  }, [ms, on]);
}
