import type { Draft, Kind, Limits, Upload } from "../app/types.ts";
import { bytes, whole } from "./format.ts";

// What to send, in which pieces, and what is checked before anything is sent.

export type PartState = "waiting" | "sending" | "sent";
/** contracts/media.md, "The upload door". */
export const PART_BYTES = 5 * 1024 * 1024;

export interface Chosen { name: string; type: string; size: number }
export type Wrong = Partial<Record<"file" | "caption", string>>;

const PHOTOS = /\.(jpe?g|png|webp|heic|heif|avif|gif)$/i;
const VIDEOS = /\.(mp4|m4v|mov|mkv|webm|avi|ts|mts|m2ts)$/i;
export const ACCEPTED = "image/jpeg,image/png,image/webp,image/heic,video/*,.mkv,.ts,.mts";

/** What the sender takes it for; what it really is, processing finds out. */
export function kindOf({ name, type }: Pick<Chosen, "name" | "type">): Kind | null {
  if (type.startsWith("image/")) return "photo";
  if (type.startsWith("video/")) return "video";
  return PHOTOS.test(name) ? "photo" : VIDEOS.test(name) ? "video" : null;
}

/** A caption's length as post-service counts it: in code points, without the blanks at its ends. */
export const lengthOf = (caption: string) => [...caption.trim()].length;

export function whatsWrong(file: Chosen | null, caption: string, limits: Limits | null): Wrong {
  const wrong: Wrong = {};
  const kind = file && kindOf(file);
  const most = limits && (kind === "video" ? limits.videoBytes : limits.photoBytes);
  if (!file) wrong.file = "Choose a photo or a video first.";
  else if (!kind) wrong.file = "This is neither a photo nor a video. Choose a photo or a video.";
  else if (file.size === 0) wrong.file = "This file is empty.";
  else if (most && file.size > most) wrong.file = `This ${kind} is ${bytes(file.size)}, larger than ${bytes(most)}.`;
  const length = lengthOf(caption);
  const room = limits?.captionCharacters ?? 2000;
  if (length > room) wrong.caption = `At most ${whole(room)} characters; this has ${whole(length)}.`;
  return wrong;
}

export function partRange(part: number, sizeBytes: number, partBytes: number): [number, number] {
  return [(part - 1) * partBytes, Math.min(part * partBytes, sizeBytes)];
}

export function partStates(upload: Pick<Upload, "parts" | "stored">): PartState[] {
  const stored = new Set(upload.stored);
  return Array.from({ length: upload.parts }, (_, i) => (stored.has(i + 1) ? "sent" : "waiting"));
}

/** A draft that was just made: storage has nothing of it yet, so nobody needs to be asked. */
export function untouched(draft: Draft, fingerprint: string): Upload {
  const parts = Math.ceil(draft.sizeBytes / PART_BYTES);
  return { draftId: draft.id, sizeBytes: draft.sizeBytes, fingerprint, partBytes: PART_BYTES, parts, stored: [], missing: Array.from({ length: parts }, (_, i) => i + 1) };
}

/** The addresses to ask for now: the part that needs one, and the next that will, 20 at a time at most. */
const MOST_ADDRESSES = 20;
export const wantAddresses = (part: number, missing: number[], have: (part: number) => boolean): number[] => [part, ...missing.filter((p) => p !== part && !have(p))].slice(0, MOST_ADDRESSES);
