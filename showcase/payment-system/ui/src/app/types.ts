// The dashboard's API as contracts/openapi/dashboard-api.yaml and demo-api.yaml give it. The development server in
// dev/ answers with these types too.

export type Currency = "usd" | "eur" | "gbp";

/** What the backend says it did, ready to show (contracts/README.md, "Facts"). */
export interface Fact {
  key: string;
  text: string;
}

export interface Page<T> {
  items: T[];
  nextCursor: string | null;
}

export interface Problem {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  code?: string;
  errors?: { field: string; message: string }[];
  facts?: Fact[];
  service?: string;
}

export interface Meta {
  app: "payment-system";
  name: "Copperbell";
  environment: string;
  jaegerUrl: string;
  lessonUrl: string;
  apiDocs: string;
  demo: boolean;
  demoShopUrl: string | null;
  currencies: string[];
}

export interface SystemHealth {
  status: "UP" | "DEGRADED";
  services: Record<string, "UP" | "DOWN">;
}

export interface Session {
  username: string;
  role: "merchant" | "operator";
  merchant: { id: string; name: string } | null;
}

export interface ChangeStream {
  state: "starting" | "streaming" | "down";
  waitingBytes: number | null;
  checkedAt: string;
  facts: Fact[];
}

export type PaymentStatus = "requires_payment_method" | "processing" | "succeeded" | "canceled";
export type AttemptStatus = "pending" | "succeeded" | "failed" | "unknown";

export interface Card {
  brand: string | null;
  last4: string;
}

export interface PaymentRow {
  id: string;
  amount: number;
  currency: string;
  description: string | null;
  status: PaymentStatus;
  lastError: string | null;
  card: Card | null;
  attempts: number;
  createdAt: string;
  updatedAt: string;
}

export interface Attempt {
  id: string;
  object: "transaction";
  paymentIntent: string;
  amount: number;
  currency: string;
  status: AttemptStatus;
  card: Card | null;
  declineCode: string | null;
  resolvedBy: "network" | "vault" | "inquiry" | "settlement" | null;
  createdAt: string;
  updatedAt: string;
  facts: Fact[];
}

export interface Payment {
  id: string;
  object: "payment_intent";
  amount: number;
  currency: string;
  description: string | null;
  status: PaymentStatus;
  lastError: string | null;
  createdAt: string;
  updatedAt: string;
  transactions: Attempt[];
}

export interface Change {
  entity: "payment_intent" | "transaction";
  entityId: string;
  op: "c" | "u" | "d" | "r";
  status: string | null;
  lsn: string;
  committedAt: string;
  recordedAt: string;
}

export interface History {
  items: Change[];
  facts: Fact[];
}

export interface Money {
  currency: string;
  amount: number;
}

export interface Balance {
  object: "balance";
  available: Money[];
}

export interface Developers {
  merchantId: string;
  name: string;
  publishableKey: string;
}

export interface WebhookEndpoint {
  id: string;
  object: "webhook_endpoint";
  url: string;
  createdAt: string;
}

export interface CreatedWebhookEndpoint extends WebhookEndpoint {
  secret: string;
}

export interface Delivery {
  id: string;
  eventId: string;
  type: "payment_intent.processing" | "payment_intent.succeeded" | "payment_intent.payment_failed" | "payment_intent.canceled";
  paymentIntent: string;
  endpointId: string;
  url: string;
  status: "pending" | "delivered" | "failed";
  attempts: number;
  maxAttempts: number;
  nextAttemptAt: string | null;
  lastError: string | null;
  createdAt: string;
  deliveredAt: string | null;
  facts: Fact[];
}

export interface DeliveryDetails extends Delivery {
  payload: string;
  attemptLog: { number: number; at: string; durationMs: number; statusCode: number | null; error: string | null }[];
}

export interface Inquiry {
  reference: string;
  paymentIntent: string;
  merchantId: string;
  amount: number;
  currency: string;
  state: "open" | "resolved" | "gave_up";
  attempts: number;
  maxAttempts: number;
  nextAt: string | null;
  result: string | null;
  openedAt: string;
}

export interface SettlementRun {
  id: string;
  date: string;
  state: "running" | "done" | "failed";
  startedBy: string;
  startedAt: string;
  finishedAt: string | null;
  cutoff: string | null;
  lines: number | null;
  matched: number | null;
  resolved: number | null;
  discrepancies: number | null;
  error: string | null;
}

export interface Side {
  status: string;
  amount: number;
  currency: string;
}

export interface Discrepancy {
  id: string;
  reference: string;
  paymentIntent: string | null;
  merchantId: string | null;
  kind: "missing_at_network" | "amount_mismatch" | "unknown_reference" | "charged_but_failed" | "settled_differently";
  ours: Side | null;
  theirs: Side | null;
  state: "open" | "closed";
  firstSeenAt: string;
  lastSeenAt: string;
  closedAt: string | null;
  closedBecause: "found_in_a_later_file" | "agrees_now" | null;
  review: { note: string; by: string; at: string } | null;
}

export interface LedgerSummary {
  accounts: { account: "network_receivable" | "merchant_payable" | "settlement_cash"; currency: string; amount: number }[];
  totals: Money[];
  journals: number;
}

export interface OpenItem {
  reference: string;
  paymentIntent: string | null;
  merchantId: string | null;
  currency: string;
  amount: number;
  since: string;
}

export interface Journal {
  id: number;
  kind: "charge" | "settlement";
  reference: string;
  merchantId: string | null;
  currency: string;
  postedAt: string;
  entries: { account: string; amount: number }[];
}

// The stand-ins (demo-api.yaml): the outside world, not Copperbell.

export interface NetworkRecord {
  reference: string;
  order: string | null;
  merchant: string | null;
  last4: string | null;
  amount: number | null;
  currency: string | null;
  status: "approved" | "declined" | "reversed";
  authCode: string | null;
  declineCode: string | null;
  at: string;
  settlement: { included: boolean; amount: number | null };
}

export interface NetworkRecords {
  approvals: number;
  items: NetworkRecord[];
}

export type FaultKind = "lose_answer" | "lose_request" | "slow_answer";

export interface Faults {
  waiting: { kind: FaultKind; delayMs: number | null }[];
  holding: number;
}

export interface WebhookMode {
  mode: "normal" | "unavailable";
  endpointId: string | null;
}

export interface ShopRequest {
  at: string;
  method: string;
  path: string;
  headers: Record<string, string>;
  body: string;
}

export interface ShopWebhook {
  at: string;
  eventId: string;
  type: string;
  paymentIntent: string;
  verified: boolean;
  repeat: boolean;
  answered: number;
}
