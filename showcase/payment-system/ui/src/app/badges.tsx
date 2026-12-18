import { StatusBadge, type Tone } from "./components";
import { words } from "./format";
import type { Attempt, AttemptStatus, Card, Delivery, Discrepancy, Inquiry, NetworkRecord, PaymentStatus, SettlementRun } from "./types";

// Each status in the product's words, with its colour.

export const PAYMENT_WORDS: Record<PaymentStatus, string> = {
  requires_payment_method: "awaiting card",
  processing: "processing",
  succeeded: "succeeded",
  canceled: "canceled",
};
const paymentTone: Record<PaymentStatus, Tone> = { requires_payment_method: "pending", processing: "info", succeeded: "ok", canceled: "pending" };
export const PaymentBadge = ({ status, testId = "payment-status" }: { status: PaymentStatus; testId?: string }) => (
  <StatusBadge tone={paymentTone[status] ?? "pending"} testId={testId} status={status}>{PAYMENT_WORDS[status] ?? words(status)}</StatusBadge>
);

const attemptTone: Record<AttemptStatus, Tone> = { pending: "info", succeeded: "ok", failed: "error", unknown: "warn" };
export const AttemptBadge = ({ attempt }: { attempt: Attempt }) => (
  <StatusBadge tone={attemptTone[attempt.status] ?? "pending"} testId="attempt-status" status={attempt.status}>
    {attempt.status === "failed" && attempt.declineCode ? `failed (${attempt.declineCode})` : attempt.status}
  </StatusBadge>
);

/** The status of a row of the history: an intent's or an attempt's. */
export const changeTone = (status: string | null): Tone =>
  ({ ...attemptTone, ...paymentTone } as Record<string, Tone>)[status ?? ""] ?? "pending";

const deliveryTone: Record<Delivery["status"], Tone> = { pending: "info", delivered: "ok", failed: "error" };
export const DeliveryBadge = ({ delivery }: { delivery: Delivery }) => {
  const retrying = delivery.status === "pending" && delivery.attempts > 0;
  return (
    <StatusBadge tone={retrying ? "warn" : deliveryTone[delivery.status]} testId="delivery-status" status={delivery.status}>
      {retrying ? "retrying" : delivery.status}
    </StatusBadge>
  );
};

const inquiryTone: Record<Inquiry["state"], Tone> = { open: "info", resolved: "ok", gave_up: "error" };
export const InquiryBadge = ({ state }: { state: Inquiry["state"] }) => <StatusBadge tone={inquiryTone[state]} testId="inquiry-state" status={state}>{words(state)}</StatusBadge>;

const runTone: Record<SettlementRun["state"], Tone> = { running: "info", done: "ok", failed: "error" };
export const RunBadge = ({ state }: { state: SettlementRun["state"] }) => <StatusBadge tone={runTone[state]} testId="run-state" status={state}>{state}</StatusBadge>;

export const DiscrepancyBadge = ({ d }: { d: Discrepancy }) => (
  <StatusBadge tone={d.state === "open" ? "warn" : "ok"} testId="discrepancy-state" status={d.state}>{d.state}</StatusBadge>
);

const networkTone: Record<NetworkRecord["status"], Tone> = { approved: "ok", declined: "error", reversed: "pending" };
export const NetworkBadge = ({ record }: { record: NetworkRecord }) => (
  <StatusBadge tone={networkTone[record.status]} testId="network-status" status={record.status}>
    {record.status === "declined" && record.declineCode ? `declined (${record.declineCode})` : record.status}
  </StatusBadge>
);

export const CardText = ({ card, testId }: { card: Card | null; testId?: string }) =>
  card ? <span data-testid={testId} className="text-sm whitespace-nowrap">{card.brand ?? "card"} <span className="font-mono text-xs">•••• {card.last4}</span></span> : <span data-testid={testId} className="text-muted-foreground">–</span>;
