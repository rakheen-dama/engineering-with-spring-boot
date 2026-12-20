import type { Page } from "@playwright/test";
import { points, type Point, type StateChange } from "./geo.ts";

// The phone's own copy: IndexedDB `fellmark` (contracts/recording.md, "The journal"), read from beside the app.

export interface Recording {
  activityId: string;
  athleteId: string;
  type: string;
  share: boolean;
  status: "recording" | "finished" | "refused";
  refusal: { code: string; detail: string; errors?: { field: string; message: string }[] } | null;
}
interface Entry {
  activityId: string;
  states: StateChange[] | null;
  points: { lat: number[]; lon: number[]; at: number[] } | null;
}
export interface Journal {
  recordings: Recording[];
  entries: Entry[];
}

export async function journalOf(page: Page): Promise<Journal> {
  return page.evaluate(async () => {
    // Opening a database that isn't there would make an empty one, and the app would find it.
    if (!(await indexedDB.databases()).some((d) => d.name === "fellmark")) throw new Error("there is no database fellmark");
    const db = await new Promise<IDBDatabase>((ok, no) => {
      const open = indexedDB.open("fellmark");
      open.onsuccess = () => ok(open.result);
      open.onerror = () => no(open.error);
    });
    try {
      const look = db.transaction(["recordings", "entries"]);
      const all = (store: string) =>
        new Promise<any[]>((ok, no) => {
          const ask = look.objectStore(store).getAll();
          ask.onsuccess = () => ok(ask.result);
          ask.onerror = () => no(ask.error);
        });
      const [recordings, entries] = await Promise.all([all("recordings"), all("entries")]);
      return { recordings, entries };
    } finally {
      db.close();
    }
  });
}

/** What the journal holds of one activity, in the order it was written. */
export function written(journal: Journal, activity: string): { states: StateChange[]; points: Point[] } {
  const mine = journal.entries.filter((e) => e.activityId === activity);
  return { states: mine.flatMap((e) => e.states ?? []), points: mine.flatMap((e) => (e.points ? points(e.points) : [])) };
}

export const isEmpty = (journal: Journal) => journal.recordings.length === 0 && journal.entries.length === 0;
