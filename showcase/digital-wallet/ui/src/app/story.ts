import { money, time, words } from "./format.ts";
import type { CashOut, CashOutStatus, LearnedBy, Movement, MovementKind, Step, TopUp, TopUpStatus } from "./types.ts";

// What each state of a payment, a top-up and a cash-out is called, and what it means for the person, in plain words.

export type Tone = "ok" | "warn" | "error" | "info" | "pending";
type Said = { word: string; tone: Tone };

export type InOrOut = TopUp | CashOut;
export const isCashOut = (item: InOrOut): item is CashOut => item.id.startsWith("co_");

const TOP_UP: Record<TopUpStatus, Said> = {
  pending: { word: "pending", tone: "info" },
  credited: { word: "credited", tone: "ok" },
  declined: { word: "declined", tone: "error" },
  needs_person: { word: "being looked into", tone: "warn" },
};

const CASH_OUT: Record<CashOutStatus, Said> = {
  requested: { word: "requested", tone: "pending" },
  on_hold: { word: "on hold", tone: "info" },
  sent: { word: "sent", tone: "info" },
  unconfirmed: { word: "unconfirmed", tone: "warn" },
  paid: { word: "paid", tone: "ok" },
  given_back: { word: "given back", tone: "error" },
  returned: { word: "returned by the bank", tone: "warn" },
  refused: { word: "refused", tone: "error" },
  needs_person: { word: "being looked into", tone: "warn" },
};

export const said = (item: InOrOut): Said =>
  (isCashOut(item) ? CASH_OUT[item.status] : TOP_UP[item.status]) ?? { word: words(item.status), tone: "pending" };

export const isOpen = (item: InOrOut) => ["pending", "requested", "on_hold", "sent", "unconfirmed"].includes(item.status);
export const waitsForPerson = (item: InOrOut) => item.status === "needs_person";

const STEPS: Record<string, string> = { requested: "requested", charged: "charged", needs_person: "a person is looking" };
export const stepWord = (item: InOrOut, step: string) =>
  STEPS[step] ?? (isCashOut(item) ? CASH_OUT[step as CashOutStatus] : TOP_UP[step as TopUpStatus])?.word ?? words(step);

const ROAD = { topUp: ["requested", "charged", "credited"], cashOut: ["requested", "on_hold", "sent", "paid"] };

/** What has happened, and, while it is under way, what comes next if all goes well. */
export function strip(item: InOrOut): { done: Step[]; ahead: string[] } {
  if (!isOpen(item)) return { done: item.steps, ahead: [] };
  const road = isCashOut(item) ? ROAD.cashOut : ROAD.topUp;
  // Without an answer it may have been sent or not; what we wait for is whether it was paid.
  const reached = Math.max(-1, ...item.steps.map((s) => road.indexOf(s.step === "unconfirmed" ? "sent" : s.step)));
  return { done: item.steps, ahead: road.slice(reached + 1) };
}

const because = (code: string | null) => (code ? ` (${words(code)})` : "");

/** What it means for the money, for the person. */
export function explain(item: InOrOut): string {
  const amount = money(item.amount);
  if (isCashOut(item)) {
    switch (item.status) {
      case "requested":
        return `We're putting ${amount} on hold first. This goes on by itself: you don't need to ask again.`;
      case "on_hold":
        return `${amount} is on hold, and your bank is being asked to take it.`;
      case "sent":
        return `${amount} is on hold until your bank says it has it.`;
      case "unconfirmed":
        return `${amount} is on hold, we're asking the bank. It hasn't answered, so nobody knows yet whether the money left. It is safe: it goes to your bank once, or comes back to you.`;
      case "paid":
        return `Your bank has ${amount}.`;
      case "given_back":
        return `Your bank didn't take it${because(item.failureCode)}. ${amount} is back in your wallet.`;
      case "returned":
        return `Your bank had it and sent it back${because(item.failureCode)}. ${amount} is back in your wallet.`;
      case "refused":
        return "There wasn't enough money in your wallet. Nothing was held, and nothing was sent.";
      case "needs_person":
        return item.steps.some((s) => s.step === "on_hold")
          ? `We're looking into it. ${amount} stays on hold until a person has found out what happened.`
          : "We're looking into it: your wallet couldn't put the money on hold. Nothing was taken, and nothing was sent.";
    }
  }
  switch (item.status) {
    case "pending":
      return `The card network hasn't said yet how it ended. ${amount} is added to your wallet once it does.`;
    case "credited":
      return `${amount} is in your wallet.`;
    case "declined":
      return `Your card was declined${because(item.declineCode)}. Nothing was charged, and nothing was added.`;
    case "needs_person":
      return "We're looking into it: what the card network says isn't what you asked for. Nothing was added to your wallet, and a person has to sort it out.";
  }
}

/** When we ask the network next, while there is something to ask. */
export function nextQuestion(item: InOrOut, now = Date.now()): string | null {
  if (!isOpen(item) || !item.nextCheckAt) return null;
  return Date.parse(item.nextCheckAt) <= now ? "We're asking the network now." : `We ask the network again at ${time(item.nextCheckAt)}.`;
}

const LEARNED: Record<NonNullable<LearnedBy>, [string, string]> = {
  event: ["event", "an event from the network told us to look, and its answer said so"],
  lookup: ["lookup", "we asked the network by ourselves; no event had told us"],
  answer: ["answer", "the network's answer to our request said so"],
};
export const learned = (by: LearnedBy): { word: string; text: string } =>
  by ? { word: LEARNED[by][0], text: LEARNED[by][1] } : { word: "not yet", text: "the network hasn't told us the outcome" };

const MOVED: Record<Exclude<MovementKind, "transfer">, Said & { what: string }> = {
  top_up: { what: "Top-up", word: "credited", tone: "ok" },
  cash_out_hold: { what: "Cash-out: put on hold", word: "on hold", tone: "info" },
  cash_out_paid: { what: "Cash-out: paid to your bank", word: "paid", tone: "ok" },
  cash_out_given_back: { what: "Cash-out: given back", word: "given back", tone: "error" },
  cash_out_returned: { what: "Cash-out: returned by the bank", word: "returned by the bank", tone: "warn" },
};

export function movementSaid(m: Movement): Said & { what: string } {
  if (m.kind !== "transfer") return MOVED[m.kind] ?? { what: words(m.kind), word: "done", tone: "pending" };
  const other = m.other?.name ?? "somebody";
  return m.effect < 0 ? { what: `You paid ${other}`, word: "paid", tone: "ok" } : { what: `${other} paid you`, word: "received", tone: "ok" };
}
