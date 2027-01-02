import type { Draft, Steps } from "../app/types.ts";
import { isAway } from "./apiError.ts";
import { several } from "./format.ts";

// What a draft says for itself (contracts/drafts.md, "Statuses"; README.md, "When something is down").

export const PROCESSING_AWAY = "Uploaded. We'll go on as soon as processing is back.";
export const STORAGE_AWAY = "Storage isn't answering. Nothing is lost, try again.";

/** Nothing of it is in the page's hands: it is asked about every 2 s. */
export const inProgress = ({ status }: Draft) => status === "finishing" || status === "uploaded" || status === "processing";

const PHOTO_PATIENCE_MS = 8_000;
/** A video's steps are worth seeing. A photo takes seconds; if it doesn't, its steps say why. */
export const wantsSteps = ({ kind, status }: Draft, forMs: number) => (status === "uploaded" || status === "processing") && (kind === "video" || forMs >= PHOTO_PATIENCE_MS);

export function said({ kind, status, upload, refusal }: Draft, steps: Steps | null, stepsError: unknown): string {
  switch (status) {
    case "uploading":
      // It may be on its way from another tab, which this one can't know.
      return `${upload?.stored ?? 0} of ${several(upload?.parts ?? 1, "part")} arrived. Unless another tab is sending it, choose the same file to go on.`;
    case "finishing":
      return "Everything arrived. Storage is putting the file together.";
    case "posted":
      return "It is on its way into your followers' feeds.";
    case "refused":
      return refusal?.text ?? "This file was refused.";
  }
  if (isAway(stepsError)) return PROCESSING_AWAY;
  if (steps?.trouble) return `Uploaded. ${steps.trouble.what === "storage" ? "Storage" : "The part that keeps posts"} isn't answering; we keep trying.`;
  if (status === "uploaded" || !steps || steps.step === "waiting") return steps?.step === "waiting" ? "Uploaded. Waiting for its turn." : status === "uploaded" ? "Uploaded. It is looked at in a moment." : kind === "photo" ? "Making every size of it." : "Looking at the video.";
  const { step, pieces } = steps;
  if (step === "checking") return "Looking at the video.";
  if (step === "cutting") return "Cutting it into pieces.";
  if (step === "making") return pieces ? `${pieces.done} of ${several(pieces.total, "piece")} are ready.` : "Making every size of it.";
  return "Publishing it.";
}
