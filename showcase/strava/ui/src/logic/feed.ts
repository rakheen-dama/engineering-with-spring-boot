/** The part of an activity that a feed sorts by. */
interface Item { activityId: string; endedAt: string }
export interface Pages<T> { items: T[]; next: string | null }

const order = (a: Item, b: Item) => Date.parse(b.endedAt) - Date.parse(a.endedAt) || (a.activityId < b.activityId ? 1 : a.activityId > b.activityId ? -1 : 0);
const key = (a: Item & { athlete: { athleteId: string } }) => `${a.athlete.athleteId}/${a.activityId}`;
type Any = Item & { athlete: { athleteId: string } };

/**
 * The newest page was asked for again while older ones are on the screen. What is new comes in, what was deleted goes, and what
 * it pushed off the first page stays. If it has nothing in common with what is here, there may be a gap: then only it counts.
 */
export function refreshed<T extends Any>(here: Pages<T>, newest: Pages<T>): Pages<T> {
  if (!here.items.length || newest.next === null) return newest;
  const known = new Set(here.items.map(key));
  if (!newest.items.some((i) => known.has(key(i)))) return newest;
  const inIt = new Set(newest.items.map(key));
  const last = newest.items.at(-1)!;
  const older = here.items.filter((i) => !inIt.has(key(i)) && order(last, i) < 0);
  return older.length ? { items: [...newest.items, ...older], next: here.next } : newest;
}

export function extended<T extends Any>(here: Pages<T>, older: Pages<T>): Pages<T> {
  const known = new Set(here.items.map(key));
  return { items: [...here.items, ...older.items.filter((i) => !known.has(key(i)))], next: older.next };
}
