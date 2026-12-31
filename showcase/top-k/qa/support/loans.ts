import type { Counted, Loan } from "./truth.ts";
import { shardOf } from "./shards.ts";

// Which titles, and how many loans of each.

/** New with every run, so that nothing lent before is in the way. */
export const RUN = process.env.QA_TITLES ?? Date.now().toString(36);

/** So many titles nobody has lent before: `qa-<run>-j1-_0A`. Capitals, small letters, digits and signs take turns, so that ties show by which order they are cut. */
export const titlesOf = (what: string, count: number): string[] =>
  Array.from({ length: count }, (_, i) => `qa-${RUN}-${what}-${"_a.B:-"[i % 6]}${i % 2 ? i.toString(36).toUpperCase() : i.toString(36)}`);
/** So many, the same number on each of four shards. */
export function titlesOnEveryShard(what: string, count: number): string[] {
  const all = titlesOf(what, count * 20);
  const chosen = [0, 1, 2, 3].flatMap((shard) => all.filter((t) => shardOf(t) === shard).slice(0, count / 4));
  if (chosen.length !== count) throw new Error("setup: these titles don't reach every shard");
  return shuffled(chosen);
}

export function shuffled<T>(all: T[]): T[] {
  const mixed = [...all];
  for (let i = mixed.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [mixed[i], mixed[j]] = [mixed[j], mixed[i]];
  }
  return mixed;
}

/** So many loans in all, the title at rank r getting 1/r of the first one's, and every title at least one. */
export function popular(titles: string[], loans: number): Counted[] {
  const sum = titles.reduce((s, _, i) => s + 1 / (i + 1), 0);
  const exact = titles.map((_, i) => loans / sum / (i + 1));
  const counts = exact.map((e) => Math.max(1, Math.floor(e)));
  let rest = loans - counts.reduce((s, c) => s + c, 0);
  // What rounding left over goes to those who lost most by it.
  for (const i of exact.map((e, i) => [e - counts[i], i]).sort((a, b) => b[0] - a[0]).map(([, i]) => i)) {
    if (rest-- <= 0) break;
    counts[i]++;
  }
  return titles.map((t, i) => [t, counts[i]]);
}
export const lent = (counts: Counted[], at: () => number): Loan[] => counts.flatMap(([titleId, n]) => Array.from({ length: n }, () => ({ titleId, at: at() })));
export function inRequestsOf<T>(size: number, all: T[]): T[][] {
  return Array.from({ length: Math.ceil(all.length / size) }, (_, i) => all.slice(i * size, (i + 1) * size));
}
