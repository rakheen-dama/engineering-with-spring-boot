import type { Clip, Status, Step, StepName, Steps, Trouble } from "../app/types.ts";
import { ApiError } from "./apiError.ts";

// What the page says: about a clip on its way, and about everything that can go wrong. Wording that contracts/README.md
// fixes ("When something is down") is kept to the letter.

export type Tone = "ok" | "warn" | "error" | "info" | "pending";

export const STORAGE_AWAY = "Storage isn't answering. This goes on by itself when it is back.";
export const NOT_UPLOADED = "Storage isn't answering, nothing was uploaded.";
export const PROCESSING_AWAY = "Processing isn't answering";
export const STARTS_WHEN_BACK = "Uploaded. Processing starts when it is back.";
export const NOT_SAVED = "Your position isn't being saved right now";
export const CANT_LOAD = "This clip can't be loaded right now.";
export const ELSEWHERE = "You carried on on another device";
export const NOT_THE_SAME = "That isn't the same file.";

export function statusWord(clip: Pick<Clip, "status">, steps?: { pieces: { done: number; total: number } | null } | null): { tone: Tone; text: string } {
  const pieces = steps?.pieces;
  const words: Record<Status, { tone: Tone; text: string }> = {
    unfinished: { tone: "warn", text: "Unfinished upload" },
    finishing: { tone: "info", text: "Storage is putting it together" },
    uploaded: { tone: "pending", text: "Uploaded, waiting for processing" },
    processing: { tone: "info", text: pieces ? `Processing, ${pieces.done} of ${pieces.total} pieces` : "Processing" },
    ready: { tone: "ok", text: "Ready" },
    refused: { tone: "error", text: "Refused" },
  };
  return words[clip.status];
}

export const onItsWay = (status: Status) => status === "finishing" || status === "uploaded" || status === "processing";

const STEP_WORDS: Record<StepName, [string, string]> = {
  uploaded: ["Uploaded", "Waiting for the file"],
  checked: ["Checked", "Checking"],
  cut: ["Cut into pieces", "Cutting into pieces"],
  transcoded: ["Transcoded", "Transcoding"],
  published: ["Published", "Publishing"],
};
export const stepWord = (s: Step) => STEP_WORDS[s.step][s.state === "running" ? 1 : 0];

/** What the page knows about processing: the last map it got, and what the newest answer was. */
export interface Seen {
  steps: Steps | null;
  away: boolean;
}
export const nothingSeen: Seen = { steps: null, away: false };

/** An outage keeps what was shown; "no run" (404) leaves nothing to show, unless a run was already seen. */
export function seen(before: Seen, answer: Steps | null, error: unknown): Seen {
  if (answer) return { steps: answer, away: false };
  if (error instanceof ApiError && !error.dropped) return { steps: before.steps, away: error.maybeLater };
  return before;
}

export interface Notice {
  testId: "processing-away" | "storage-away" | "video-away";
  text: string;
}

export function outage(status: Status, { steps, away }: Seen): Notice | null {
  if (!onItsWay(status)) return null;
  if (away) {
    if (status !== "processing") return { testId: "processing-away", text: `${PROCESSING_AWAY}. ${status === "uploaded" ? STARTS_WHEN_BACK : "Processing starts when it is back."}` };
    return { testId: "processing-away", text: steps ? `${PROCESSING_AWAY}. This is how far it was; it goes on when it is back.` : `${PROCESSING_AWAY}. It goes on when it is back.` };
  }
  return steps?.trouble ? troubled(steps.trouble) : null;
}

const troubled = ({ what }: Trouble): Notice =>
  what === "storage" ? { testId: "storage-away", text: STORAGE_AWAY } : { testId: "video-away", text: "The service that keeps the clips isn't answering. This goes on by itself when it is back." };

const SERVICES: Record<string, string> = { "video-service": "The service that keeps clips and positions", "processing-service": "Processing" };

/** Any error, as a sentence for whoever sits in front of it. */
export function said(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something on this page went wrong. Reload it.";
  const service = SERVICES[error.problem.service ?? ""] ?? "Benchreel";
  switch (error.code) {
    case "storage-unavailable": return "Storage isn't answering right now.";
    case "database-unavailable": return "The list of clips can't be reached right now. What is playing plays on.";
    case "positions-unavailable": return `${NOT_SAVED}.`;
    case "temporal-unavailable": return `${PROCESSING_AWAY}.`;
    case "upstream-unavailable": return `${service} can't be reached right now.`;
    case "upstream-timeout": return `${service} didn't answer in time.`;
    case "busy": return "Too much is going on at once. Try again in a moment.";
    case "too-many-unfinished": return "You have three unfinished uploads already. Go on with one of them, or discard one.";
    case "different-file": return NOT_THE_SAME;
    case "upload-finished": return "This upload is finished already: it is a clip on your bench now.";
    case "parts-missing": return "Some parts didn't reach storage. Going on sends them again.";
    case "makers-only": return "Only makers can do this. Switch to Mara or Tomas at the top.";
    case "not-found": return "There is no such thing here, or it isn't yours.";
    case "invalid-request": return error.problem.errors?.length ? "Something in the form isn't right." : "Benchreel didn't accept this request.";
  }
  if (error.status === 0) return "Benchreel isn't answering. Check your connection.";
  return error.status >= 500 ? "Something on our side went wrong. Try again in a moment." : error.detail || error.title;
}
