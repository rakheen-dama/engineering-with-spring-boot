import type { Draft } from "../app/types.ts";
import type { Phase } from "./uploadJob.ts";

// Uploads that don't go on by themselves. Their owner believes they are posted, so every screen says it.

/**
 * A draft from elsewhere (a phone, another browser) may be on its way. A part is given up after 30 s without a byte, or 2 min
 * without an answer, so after this long without a report nobody is sending it.
 */
export const QUIET_MS = 150_000;

export interface Around {
  /** This browser has sent some of it. */
  begunHere(id: string): boolean;
  /** What this browser's tabs are sending at this moment; null: it can't tell. */
  sending: ReadonlySet<string> | null;
  /** How long nothing of it has changed. */
  quietMs(id: string): number;
}

/** The drafts that no page is sending, as far as can be known. */
export const standingStill = (drafts: Draft[], { begunHere, sending, quietMs }: Around): ReadonlySet<string> =>
  new Set(drafts.filter(({ id, status }) => status === "uploading" && !sending?.has(id) && ((sending !== null && begunHere(id)) || quietMs(id) >= QUIET_MS)).map((d) => d.id));

/** Those that have stopped: of this page's own by what they do, of the others by whether they stand still. */
export const stopped = (drafts: Draft[], phaseOf: (id: string) => Phase | undefined, still: ReadonlySet<string>): Draft[] =>
  drafts.filter(({ id, status }) => status === "uploading" && (phaseOf(id) === undefined ? still.has(id) : phaseOf(id) === "stopped"));
