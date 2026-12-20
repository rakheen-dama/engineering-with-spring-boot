import type { ActivityType, Points, StateChange } from "../recorder/types.ts";

// What the API answers (contracts/openapi/public-api.yaml).

export interface Problem { title?: string; status?: number; detail?: string; code?: string; errors?: { field: string; message: string }[]; service?: string; missingFrom?: number }
export interface Fact { key: string; text: string }
export interface Meta { app: string; name: string; environment: string; jaegerUrl: string; lessonUrl: string; apiDocs: string; demo: boolean }
export interface Athlete { athleteId: string; name: string; country: string }
export interface Items<T> { items: T[] }
export interface Friend { athlete: Athlete; status: "friends" | "asks-you" | "asked" }
export interface Outline { lat: number[]; lon: number[] }
export interface Activity {
  activityId: string; athlete: Athlete; type: ActivityType; startedAt: string; endedAt: string; distanceMeters: number; movingSeconds: number; elapsedSeconds: number; points: number; outline: Outline;
}
export interface ActivityPage extends Activity { state: "COMPLETE" | "DELETED"; states: StateChange[]; version: number; facts: Fact[] }
export interface Feed extends Items<Activity> { nextCursor: string | null; facts: Fact[] }
export interface RouteAnswer { points: Points; facts: Fact[] }
export interface Out { athleteId: string; activityId: string; type: ActivityType; state: "RECORDING" | "PAUSED" | "FINISHED"; distanceMeters: number; movingSeconds: number; heardAt: string }
export interface OutNow extends Items<Out> { serverTime: string }
export interface BoardEntry { rank: number; athleteId: string; metres: number }
export type Window = "day" | "week" | "month" | "all-time";
export interface Board { type: ActivityType; region: string; window: Window; entries: BoardEntry[]; me: BoardEntry | null; facts: Fact[] }
export interface Companion { athlete: Athlete; type: ActivityType; outing: { activityId: string; startedAt: string; endsAt: string; distanceMeters: number; points: number } | null; unsaved: number }
export interface Companions extends Items<Companion> { seeded: boolean }
