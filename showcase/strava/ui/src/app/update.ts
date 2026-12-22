import { useSyncExternalStore } from "react";

// The service worker keeps the page and its files, so that Fellmark opens without a signal (src/worker/sw.js). A new version
// takes over for the next page that is opened. This one goes on as it is: it has everything it needs in memory, and a ride may
// be under way.

let newer = false;
const listeners = new Set<() => void>();

export function keepForOffline() {
  if (!("serviceWorker" in navigator)) return;
  const { serviceWorker } = navigator;
  const first = !serviceWorker.controller;
  let changes = 0;
  serviceWorker.addEventListener("controllerchange", () => {
    if (first && changes++ === 0) return; // the first worker of all: this page is the newest
    newer = true;
    listeners.forEach((l) => l());
  });
  serviceWorker.register("/sw.js", { updateViaCache: "none" }).then((registration) => {
    document.addEventListener("visibilitychange", () => !document.hidden && void registration.update().catch(() => {}));
  }, () => {}); // storage is blocked, or no network: the page works, but won't open without one
}

export const useUpdate = () => useSyncExternalStore((l) => {
  listeners.add(l);
  return () => void listeners.delete(l);
}, () => newer);
