import type { Limits, Upload } from "../app/types.ts";
import { clock, limit, plural } from "./format.ts";

// What to send, in which pieces, and what is checked before anything is sent.

export type PartState = "waiting" | "sending" | "sent";

export interface Draft {
  title: string;
  summary: string;
}
export type Wrong = Partial<Record<"file" | "title" | "summary", string>>;

/** Length as a person counts it: "é" typed as two code points, or an emoji, is what video-service counts (code units in Java). */
export function whatsWrong(file: { size: number } | null, draft: Draft, limits: Limits | null): Wrong {
  const wrong: Wrong = {};
  if (!file) wrong.file = "Choose a file first.";
  else if (file.size === 0) wrong.file = "This file is empty.";
  else if (limits && file.size > limits.fileBytes) wrong.file = `This file is larger than ${limit(limits.fileBytes)}.`;
  const title = draft.title.trim();
  if (!title) wrong.title = "Give it a title.";
  else if (title.length > 100) wrong.title = `At most 100 characters; this has ${title.length}.`;
  if (draft.summary.trim().length > 200) wrong.summary = `At most 200 characters; this has ${draft.summary.trim().length}.`;
  return wrong;
}

/** What the browser can already tell about the picture and length. Only a warning: processing-service decides. */
export function looksRefused(seen: { seconds: number; width: number; height: number } | null, limits: Limits | null): string | null {
  if (!seen || !limits) return null;
  if (Number.isFinite(seen.seconds) && seen.seconds > limits.clipSeconds + 0.5) return `This looks ${clock(seen.seconds)} long. Clips over ${plural(Math.round(limits.clipSeconds / 60), "minute")} are refused after the upload.`;
  if (Math.max(seen.width, seen.height) > limits.width || Math.min(seen.width, seen.height) > limits.height) return `The picture is ${seen.width} × ${seen.height}. Pictures over ${limits.width} × ${limits.height} are refused after the upload.`;
  return null;
}

export function partRange(part: number, sizeBytes: number, partBytes: number): [number, number] {
  return [(part - 1) * partBytes, Math.min(part * partBytes, sizeBytes)];
}

export function partStates(upload: Pick<Upload, "parts" | "stored">): PartState[] {
  const stored = new Set(upload.stored);
  return Array.from({ length: upload.parts }, (_, i) => (stored.has(i + 1) ? "sent" : "waiting"));
}

/** The addresses to ask for now: the part that needs one, and the next that will, 20 at a time at most. */
export const MOST_ADDRESSES = 20;
export function wantAddresses(part: number, waiting: number[], have: (part: number) => boolean): number[] {
  return [part, ...waiting.filter((p) => p !== part && !have(p))].slice(0, MOST_ADDRESSES);
}

export const alreadyHere = (stored: number, parts: number) => `${stored} of ${parts} parts are already here.`;
