// The words of contracts/recording.md.

export type ActivityType = "RUN" | "RIDE";
export type State = "STARTED" | "PAUSED" | "COMPLETE";
/** `at`: ISO 8601, UTC, milliseconds. */
export interface StateChange { state: State; at: string }
/** Columns of the same length; `at` in milliseconds since 1970. */
export interface Points { lat: number[]; lon: number[]; at: number[] }
export interface Position { lat: number; lon: number; at: number }

export const noPoints = (): Points => ({ lat: [], lon: [], at: [] });
export const iso = (ms: number) => new Date(ms).toISOString();

/** What the server said when it refused (RFC 9457), as the journal keeps it. */
export interface Refusal {
  status: number;
  title?: string;
  detail: string;
  code?: string;
  errors?: { field: string; message: string }[];
}

/** One row of the journal's store `recordings`. */
export interface Stored {
  activityId: string;
  athleteId: string;
  type: ActivityType;
  share: boolean;
  status: "recording" | "finished" | "refused";
  refusal: Refusal | null;
}

/** One row of the journal's store `entries`: what one write added. */
export interface Entry { activityId: string; states: StateChange[]; points: Points }
