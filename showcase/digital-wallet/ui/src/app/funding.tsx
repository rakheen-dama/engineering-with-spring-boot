import type { ReactNode } from "react";
import { StatusBadge, Link, Money, Mono } from "./components";
import { useData, useFacts, useNews } from "./context";
import { dateTime } from "./format";
import { storyPath } from "./route";
import { explain, isCashOut, isOpen, nextQuestion, said, waitsForPerson, type InOrOut } from "./story";
import type { PaymentMethod } from "./types";

// A top-up or cash-out, wherever it is shown.

export const methodText = (m: PaymentMethod) => `${m.brand} •••• ${m.last4}`;
export const Method = ({ method }: { method: PaymentMethod }) => <span className="whitespace-nowrap">{method.brand} <Mono>•••• {method.last4}</Mono></span>;

export function FundingBadge({ item, testId = "funding-status" }: { item: InOrOut; testId?: string }) {
  const { word, tone } = said(item);
  return <StatusBadge tone={tone} testId={testId} status={item.status}>{word}</StatusBadge>;
}

/** What it means for the money, and when we ask next. */
export function Explained({ item, testId = "funding-explained" }: { item: InOrOut; testId?: string }) {
  const next = nextQuestion(item);
  return (
    <p data-testid={testId} className="text-sm break-words">
      {explain(item)}
      {next && <> <span data-testid="next-question" className="text-muted-foreground tabular-nums">{next}</span></>}
    </p>
  );
}

/** One line of a list. It explains itself while something is still to be known. */
export function FundingRow({ item }: { item: InOrOut }) {
  const unsettled = isOpen(item) || waitsForPerson(item);
  return (
    <li data-testid="funding-row" data-id={item.id} data-status={item.status} className="space-y-1 py-2.5 text-sm">
      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
        <Link to={storyPath(item.id)} className="font-medium text-primary underline-offset-4 hover:underline focus-visible:outline-2 focus-visible:outline-ring">
          {isCashOut(item) ? "Cash-out" : "Top-up"} of <Money cents={item.amount} />
        </Link>
        <FundingBadge item={item} />
      </div>
      <p className="text-xs text-muted-foreground tabular-nums">{dateTime(item.createdAt)} · <Method method={item.paymentMethod} /></p>
      {unsettled && <Explained item={item} />}
    </li>
  );
}

export const anyOpen = (page: { items: InOrOut[] }) => (page.items.some(isOpen) ? 2000 : null);

/** One that was just asked for, read again until it has ended. */
export function LiveFunding({ first, children }: { first: InOrOut; children?: ReactNode }) {
  const path = isCashOut(first) ? `/api/cash-outs/${first.id}` : `/api/top-ups/${first.id}`;
  const read = useData<InOrOut>(path, (item) => (isOpen(item) ? 1500 : null));
  const item = read.data ?? first;
  useNews([item]);
  useFacts(item.facts);
  return (
    <div data-testid="outcome" data-id={item.id} data-status={item.status} className="space-y-2">
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-medium">{isCashOut(item) ? "Cash-out" : "Top-up"} of <Money cents={item.amount} /></span>
        <FundingBadge item={item} testId="outcome-status" />
      </div>
      {children}
      <div aria-live="polite"><Explained item={item} testId="outcome-explained" /></div>
    </div>
  );
}
