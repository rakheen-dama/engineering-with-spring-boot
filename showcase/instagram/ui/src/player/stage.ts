import { Stage } from "../logic/stage";

// The one stage of this page, and what moves on it: scrolling, the window, the tab, and whether somebody wants less motion.

const still = window.matchMedia("(prefers-reduced-motion: reduce)");

/** Between the bar at the top and the ones at the bottom, for which the page leaves room. */
function uncovered() {
  const page = document.getElementById("root")?.firstElementChild;
  return { top: page?.querySelector("header")?.offsetHeight ?? 0, bottom: window.innerHeight - (page ? parseFloat(getComputedStyle(page).paddingBottom) || 0 : 0) };
}
export const stage = new Stage(uncovered, !still.matches);

let asked = false;
/** Looks once before the next picture is drawn, however often something moved. */
export function lookSoon() {
  if (asked) return;
  asked = true;
  requestAnimationFrame(() => {
    asked = false;
    stage.look();
  });
}
window.addEventListener("scroll", lookSoon, { passive: true });
window.addEventListener("resize", lookSoon);
document.addEventListener("visibilitychange", () => stage.hide(document.hidden));
still.addEventListener("change", () => stage.let(!still.matches));

/** Videos begin without sound. Once somebody turned it on, the next ones have it too. */
const listeners = new Set<() => void>();
export const sound = {
  on: false,
  turn(on: boolean) {
    sound.on = on;
    listeners.forEach((l) => l());
  },
  subscribe(listener: () => void) {
    listeners.add(listener);
    return () => void listeners.delete(listener);
  },
};
