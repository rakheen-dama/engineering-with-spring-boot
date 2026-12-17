// The JSON the gateway's /api returns (one service behind each path).

export type EventType = "order.created" | "order.paid" | "order.shipped";
export const EVENT_TYPES: EventType[] = ["order.created", "order.paid", "order.shipped"];

export interface Meta {
  app: string;
  environment: string;
  jaegerUrl: string;
  lessonUrl: string;
  apiDocs: string;
  demoMerchant: boolean;
  accounts: string[];
}

// subscription-service
export interface Endpoint {
  id: string;
  accountId: string;
  url: string;
  eventTypes: EventType[];
  status: "PENDING_VERIFICATION" | "ACTIVE" | "DISABLED";
  version: number;
  createdAt: string;
  previousSecretExpiresAt: string | null;
}
export interface Registration {
  endpoint: Endpoint;
  secret: string | null;
  verification: string;
}
export interface Rotation {
  endpoint: Endpoint;
  secret: string;
  previousExpiresAt: string;
}

// delivery-service
export type HealthState = "HEALTHY" | "FAILING" | "OPEN" | "PROBING" | "GONE";
export interface EndpointHealth {
  endpointId: string;
  url: string;
  replicaStatus: string;
  replicaVersion: number;
  replicaUpdatedAt: string;
  state: HealthState;
  consecutiveFailures: number;
  openUntil: string | null;
  gone: boolean;
  pending: number;
  inFlight: number;
}
export type DeliveryStatus = "PENDING" | "IN_FLIGHT" | "DELIVERED" | "DEAD" | "CANCELLED";
export interface DeliverySummary {
  id: number;
  eventId: string;
  eventType: EventType;
  subject: string | null;
  endpointId: string;
  status: DeliveryStatus;
  attempts: number;
  nextAttemptAt: string;
  createdAt: string;
  finishedAt: string | null;
  lastOutcome: string | null;
}
export interface DeliveryPage {
  items: DeliverySummary[];
  nextBefore: number | null;
  maxAttempts: number;
}
export interface Attempt {
  attempt: number;
  startedAt: string;
  durationMs: number;
  statusCode: number | null;
  error: string | null;
  responseBody: string | null;
  nextAttemptAt: string | null;
}
export interface TimelineEntry {
  run: number;
  attempt: number;
  kind: "RESULT" | "NO_RESULT" | "IN_FLIGHT";
  result: Attempt | null;
  note: string | null;
}
export interface DeliveryDetail {
  delivery: DeliverySummary;
  payload: string;
  occurredAt: string | null;
  receivedAt: string;
  fanOut: number;
  claim: number;
  leaseUntil: string | null;
  maxAttempts: number;
  retryCeilingMs: number | null;
  attempts: Attempt[];
  timeline: TimelineEntry[];
}

// orders-service
export interface Order {
  id: string;
  accountId: string;
  amountCents: number;
  status: "CREATED" | "PAID" | "SHIPPED";
  version: number;
  createdAt: string;
}

// merchant-app (the demo merchant, outside the platform)
export interface Rule {
  type: EventType | null;
  action: "fail" | "hold";
  status: number | null;
  times: number | null;
  retryAfter: number | null;
}
export interface HookView {
  name: string;
  secrets: { fingerprint: string; preview: string }[];
  rules: Rule[];
  refuseChallenge: boolean;
  held: { id: string; type: string | null; webhookId: string | null; since: string }[];
  released: boolean;
}
export interface ReceivedRequest {
  id: number;
  hook: string;
  at: string;
  type: string | null;
  webhookId: string | null;
  headers: Record<string, string>;
  body: string;
  status: number;
  verdict: string;
}
export interface MirroredOrder {
  orderId: string;
  status: string;
  version: number;
  updatedAt: string;
}
export interface Revenue {
  entries: { orderId: string; amountCents: number; webhookId: string; bookedAt: string }[];
  count: number;
  totalCents: number;
}
export interface SystemHealth {
  status: "UP" | "DEGRADED";
  services: Record<string, "UP" | "DOWN">;
}
