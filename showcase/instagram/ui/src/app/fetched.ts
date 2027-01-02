import { Fetched } from "../logic/fetched";

/** What this page's browser fetched from the edge. */
export const fetched = new Fetched();

try {
  new PerformanceObserver((list) => (list.getEntries() as PerformanceResourceTiming[]).forEach((e) => fetched.add(e))).observe({ type: "resource", buffered: true });
} catch {
  // Then "Behind the scenes" knows a little less.
}
