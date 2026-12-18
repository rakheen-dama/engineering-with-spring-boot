// The shapes of contracts/openapi/public-api.yaml and demo-api.yaml. Amounts are whole cents, times ISO 8601 UTC.

export interface Fact {
  key: string;
  text: string;
}

export interface Problem {
  title?: string;
  status?: number;
  detail?: string;
  code?: string;
  errors?: { field: string; message: string }[];
  balance?: number;
  service?: string;
  facts?: Fact[];
}

export interface Page<T> {
  items: T[];
  nextCursor: string | null;
}

export interface Meta {
  app: string;
  name: string;
  environment: string;
  jaegerUrl: string;
  lessonUrl: string;
  apiDocs: string;
  demo: boolean;
  accountSwitcher: boolean;
}

export interface SystemHealth {
  status: "UP" | "DEGRADED";
  services: Record<string, "UP" | "DOWN">;
}

export interface Person {
  handle: string;
  name: string;
  kind: "person" | "shop";
}

/** Only from the account switcher: a user id opens an account, so it is never shown. */
export interface PersonToActAs extends Person {
  userId: string;
  createdAt: string;
}

export interface Wallet extends Person {
  balance: number;
  onHold: number;
}

export type MovementKind = "transfer" | "top_up" | "cash_out_hold" | "cash_out_paid" | "cash_out_given_back" | "cash_out_returned";

export interface Movement {
  id: string;
  kind: MovementKind;
  amount: number;
  effect: number;
  other: Person | null;
  note: string | null;
  reference: string | null;
  occurredAt: string;
}

export interface Entry {
  account: string;
  amount: number;
}

export interface MovementWithEntries {
  movement: Movement;
  entries: Entry[];
}

export interface MovementDetails extends MovementWithEntries {
  related: MovementWithEntries[];
}

export interface TransferRequest {
  to: string;
  amount: number;
  note: string | null;
}

export interface TransferAnswer extends MovementWithEntries {
  replayed: boolean;
  facts: Fact[];
}

export interface Outbox {
  waiting: number;
  oldestAt: string | null;
  facts: Fact[];
}

export interface PaymentMethod {
  id: string;
  kind: "card" | "bank";
  brand: string;
  last4: string;
  createdAt: string;
}

export interface FundingRequest {
  paymentMethodId: string;
  amount: number;
}

export type LearnedBy = "event" | "lookup" | "answer" | null;

export interface Step {
  step: string;
  at: string;
  /** The ledger's movement, if it moved money. */
  movementId: string | null;
}

interface InOrOut {
  id: string;
  amount: number;
  paymentMethod: PaymentMethod;
  learnedBy: LearnedBy;
  steps: Step[];
  nextCheckAt: string | null;
  createdAt: string;
  facts: Fact[];
}

export type TopUpStatus = "pending" | "credited" | "declined" | "needs_person";
export interface TopUp extends InOrOut {
  status: TopUpStatus;
  declineCode: string | null;
}

export type CashOutStatus = "requested" | "on_hold" | "sent" | "unconfirmed" | "paid" | "given_back" | "returned" | "refused" | "needs_person";
export interface CashOut extends InOrOut {
  status: CashOutStatus;
  failureCode: string | null;
}

export interface Notification {
  movementId: string;
  kind: MovementKind;
  text: string;
  occurredAt: string;
  storedAt: string;
  read: boolean;
  facts: Fact[];
}

export interface Notifications extends Page<Notification> {
  unread: number;
}

export interface Found {
  count: number;
  ids: string[];
}

export interface LedgerCheck {
  id: number;
  startedAt: string;
  finishedAt: string;
  addsUp: boolean;
  movements: number;
  outOfBalance: Found;
  differing: Found;
  total: number;
  accounts: { name: string; balance: number }[];
  peopleHold: number;
}

export interface Difference {
  kind: "top_up" | "cash_out";
  reference: string;
  there: number;
  here: number;
  booked: number;
  why: "in_progress" | "needs_person" | "unexplained";
  since: string | null;
}

export interface Sides {
  there: number;
  here: number;
}

export interface NetworkCheck {
  id: number;
  startedAt: string;
  finishedAt: string;
  agrees: boolean;
  charged: Sides;
  paidOut: Sides;
  onHold: { ledger: number; openCashOuts: number };
  differences: Difference[];
  unexplained: number;
}

// ── the outside world (demo) ──

export const FAULTS = ["quiet", "loseNextEvent", "repeatNextEvent", "failNextPayout", "overchargeNextCard"] as const;
export type Fault = (typeof FAULTS)[number];
export type Faults = Record<Fault, boolean> & { lostEvents: number };

interface Recorded {
  id: string;
  reference: string;
  amount: number;
  failureCode: string | null;
  createdAt: string;
  settledAt: string | null;
}

export interface Charge extends Recorded {
  status: "processing" | "succeeded" | "failed";
}

export interface Payout extends Recorded {
  status: "processing" | "paid" | "failed" | "returned";
}

export interface NetworkEvent {
  id: string;
  type: string;
  reference: string;
  state: "waiting" | "delivered" | "lost" | "given_up";
  attempts: number;
  createdAt: string;
  deliveredAt: string | null;
}

export interface NetworkRecords {
  charges: Charge[];
  payouts: Payout[];
  events: NetworkEvent[];
}

export interface CrowdRun {
  id: string;
  kind: "lunch_rush" | "back_and_forth";
  state: "preparing" | "paying" | "finishing" | "done" | "failed";
  shop: string | null;
  people: string[];
  startedAt: string;
  firstPaymentAt: string | null;
  endedAt: string | null;
  error: string | null;
  told: {
    payments: number;
    paid: number;
    paidAmount: number;
    repeated: number;
    refused: number;
    failed: number;
    waiting: number;
    givenUp: number;
    retries: number;
  };
  /** Null before the first payment, and of a run that ended without being able to read it. */
  ledger: { received: number; agrees: boolean } | null;
}
