import type { Place } from "../logic/geo.ts";

// What the API answers (contracts/openapi/public-api.yaml).

export type RideStatus = "MATCHING" | "MATCHED" | "PICKED_UP" | "COMPLETED" | "CANCELLED" | "NO_DRIVERS";
export interface Problem { title?: string; status?: number; detail?: string; code?: string; errors?: { field: string; message: string }[]; service?: string; rideId?: string; rideStatus?: RideStatus }
export interface Fact { key: string; text: string; at?: string }
export interface Meta { app: string; name: string; environment: string; jaegerUrl: string; temporalUrl: string; lessonUrl: string; apiDocs: string; demo: boolean }
export type Role = "RIDER" | "DRIVER" | "DISPATCHER";
export interface Person { id: string; name: string; role: Role; car: string | null; plate: string | null }
export interface Position extends Place { seenAt: string }
export interface Fare { fareId: string; pickup: Place; destination: Place; metres: number; seconds: number; cents: number; currency: "USD"; expiresAt: string; serverTime: string }
export interface Ride {
  rideId: string; status: RideStatus; riderName: string; driver: { name: string; car: string; plate: string } | null; pickup: Place; destination: Place; metres: number; seconds: number; cents: number; currency: "USD";
  requestedAt: string; matchBy: string; matchedAt: string | null; pickedUpAt: string | null; endedAt: string | null; cancelledBy: "RIDER" | "DRIVER" | null; asked: number;
}
export interface RidePage extends Ride { serverTime: string; facts: Fact[] }
export interface CurrentRide { ride: Ride | null; serverTime: string }
export interface Trips { items: Ride[]; nextCursor: string | null }
export interface CarAnswer { position: Position | null; serverTime: string }
export interface Offer { offerId: string; rideId: string; riderName: string; pickup: Place; metres: number; seconds: number; cents: number; currency: "USD"; expiresAt: string }
export interface DriverNow { offer: Offer | null; ride: Ride | null; restingUntil: string | null; serverTime: string; facts: Fact[] }
export type Outcome = "OPEN" | "ACCEPTED" | "DECLINED" | "WITHDRAWN" | "EXPIRED";
export interface SearchOffer { offerId: string; driverId: string; driverName: string; offeredAt: string; expiresAt: string; answeredAt: string | null; outcome: Outcome; metres: number | null; region: string | null }
export interface Search { ride: Ride; offers: SearchOffer[] }
export interface Searches { items: Search[]; serverTime: string }
export interface Region { region: string; shard: number; border: Place[] }
export interface FreeDrivers { drivers: { driverId: string; position: Position }[]; regions: Region[]; serverTime: string; facts: Fact[] }
export interface Concert { riders: number; requested: number; matched: number; nobody: number; failed: number; startedAt: string | null; settledAt: string | null }
export interface City { ready: boolean; drivers: { onDuty: number; silent: number; onRide: number }; concert: Concert | null; partners: { maps: boolean; push: boolean } }
