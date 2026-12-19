// contracts/openapi/public-api.yaml, as the page reads it.

export type QualityName = "720p" | "480p" | "240p";
export type Status = "unfinished" | "finishing" | "uploaded" | "processing" | "ready" | "refused";
export type StepName = "uploaded" | "checked" | "cut" | "transcoded" | "published";

export interface Fact { key: string; text: string }
export interface Bench { id: string; name: string }
export interface Person { id: string; name: string; role: "maker" | "learner"; bench: Bench | null }
export interface Meta { app: string; name: string; environment: string; jaegerUrl: string; temporalUrl: string; lessonUrl: string; apiDocs: string; people: boolean }
export interface Page<T> { items: T[]; nextCursor: string | null }

export interface ClipCard { id: string; title: string; summary: string; bench: Bench; lengthSeconds: number; stillUrl: string; readyAt: string }
export interface Shelf { benches: { bench: Bench; clips: ClipCard[]; nextCursor: string | null }[] }
export interface Positions { items: { clip: ClipCard; position: number; reportedAt: string }[]; facts: Fact[] }

export interface PieceState { state: "waiting" | "running" | "done"; tries: number }
export interface Step { step: StepName; state: "waiting" | "running" | "done" | "failed"; startedAt: string | null; endedAt: string | null }
export interface Processing {
  workflowId: string;
  state: "running" | "finished";
  steps: Step[];
  pieces: { total: number; done: number; tries: number } | null;
  qualities: { name: QualityName; pieces: PieceState[] }[];
}
export interface Trouble { what: "storage" | "video-service"; since: string; nextTryAt: string | null }
export type Steps = Processing & { trouble: Trouble | null; facts: Fact[] };

export interface Clip {
  id: string;
  title: string;
  summary: string;
  bench: Bench;
  status: Status;
  sizeBytes: number | null;
  createdAt: string;
  uploadedAt: string | null;
  readyAt: string | null;
  lengthSeconds: number | null;
  stillUrl: string | null;
  upload: { parts: number; stored: number } | null;
  refusal: { reason: string; text: string } | null;
  processing: Processing | null;
  version: number;
  facts: Fact[];
}

export interface Quality { name: QualityName; width: number; height: number; bitsPerSecond: number }
export interface Watch { playlistUrl: string; expiresAt: string; lengthSeconds: number; sound: boolean; qualities: Quality[] }
export interface Viewing { viewing: number; startAt: number; facts: Fact[] }
export interface Heard { result: "saved" | "late" | "superseded"; position: number; facts: Fact[] }

export interface Limits { fileBytes: number; clipSeconds: number; unfinished: number; width: number; height: number }
export interface Uploads { limits: Limits; items: Clip[] }
export interface Upload { clipId: string; title: string; summary: string; sizeBytes: number; fingerprint: string; partBytes: number; parts: number; stored: number[]; missing: number[] }
export interface Addresses { items: { part: number; url: string }[]; expiresAt: string }
export interface Finished { clipId: string; status: Status; facts: Fact[] }

export interface Problem { title?: string; status?: number; detail?: string; code?: string; errors?: { field: string; message: string }[]; service?: string; missing?: number[] }
