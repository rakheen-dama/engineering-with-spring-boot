import type { Fact } from "./api";

// The JSON the app's /api returns.

export interface Meta {
  app: string;
  environment: string;
  jaegerUrl: string;
  lessonUrl: string;
  apiDocs: string;
  demoCrowd: boolean;
  buyers: string[];
  limit: number;
  holdSeconds: number;
}
export interface SystemHealth {
  status: "UP" | "DEGRADED";
  services: Record<string, "UP" | "DOWN">;
}

export interface EventSummary {
  id: number;
  name: string;
  seatRows: number;
  seatsPerRow: number;
  createdAt: string;
  seats: number;
  seatsLeft: number;
  standing: number;
  standingLeft: number;
}
export type SeatState = "available" | "held-by-you" | "held" | "sold";
export interface Seat {
  label: string;
  row: string;
  number: number;
  state: SeatState;
}
export interface Ticket {
  id: string;
  seat: string | null;
}
export interface Order {
  id: string;
  eventId: number;
  eventName: string;
  buyer: string;
  status: "held" | "paid" | "released" | "expired";
  expiresAt: string;
  seats: string[];
  standing: number;
  tickets: Ticket[];
  createdAt: string;
  finishedAt: string | null;
  serverTime: string;
}
export interface OrderResult {
  order: Order;
  facts: Fact[];
}
export interface EventPage {
  event: EventSummary;
  seats: Seat[];
  you: { buyer: string; paid: number; held: number; limit: number; holds: Order[] } | null;
  serverTime: string;
}
export interface Stats {
  eventId: number;
  seats: { total: number; available: number; held: number; sold: number; tickets: number; soldTwice: number };
  standing: { stock: number; onHand: number; held: number; tickets: number; pool: number; poolCap: number };
  orders: { heldOrders: number; paidOrders: number; tickets: number };
  buyer: { buyer: string; paid: number; held: number; limit: number } | null;
  ok: boolean;
  problems: string[];
}

// The demo crowd (outside the product)
export type Scenario = "same-seat" | "whole-event" | "groups" | "standing-rush" | "many-tabs";
export interface Run {
  id: string;
  scenario: Scenario;
  eventId: number;
  buyers: number;
  done: boolean;
  told: Record<"held" | "taken" | "sold-out" | "limit-reached" | "error", number>;
  paid: number;
  paymentsRefused: number;
  tickets: number;
  results: { name: string; answer: string; seats: string[]; standing: number; paid: boolean | null; detail: string | null }[];
}
