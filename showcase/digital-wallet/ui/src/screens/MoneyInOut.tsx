import { Empty, ErrorBanner, ListState, Pager, Refresh, Section } from "@/app/components";
import { useData, useNews, usePage } from "@/app/context";
import { dateTime } from "@/app/format";
import { anyOpen, FundingRow, Method } from "@/app/funding";
import type { InOrOut } from "@/app/story";
import type { CashOut, PaymentMethod, TopUp } from "@/app/types";

// Every top-up and cash-out, with where it stands at the payment network.

export function MoneyScreen() {
  const methods = useData<{ items: PaymentMethod[] }>("/api/payment-methods");
  return (
    <div className="space-y-4">
      <h1 className="text-lg font-semibold">Money in and out</h1>
      <div className="grid items-start gap-4 lg:grid-cols-2">
        <InOrOutList<TopUp> title="Top-ups" path="/api/top-ups" testId="top-ups" />
        <InOrOutList<CashOut> title="Cash-outs" path="/api/cash-outs" testId="cash-outs" />
      </div>
      <Section title="Linked cards and banks" testId="methods" actions={<Refresh list={methods} testId="methods-refresh" />}>
        <ErrorBanner error={methods.error} testId="methods-error" />
        {!methods.data && !methods.error && <Empty>Loading…</Empty>}
        {methods.data?.items.length === 0 && <Empty>None yet. Link one on the Wallet screen.</Empty>}
        <ul className="divide-y text-sm">
          {methods.data?.items.map((m) => (
            <li key={m.id} data-testid="method" data-last4={m.last4} className="flex flex-wrap justify-between gap-3 py-2">
              <span>{m.kind === "card" ? "Card" : "Bank"}: <Method method={m} /></span>
              <span className="text-xs text-muted-foreground tabular-nums">linked {dateTime(m.createdAt)}</span>
            </li>
          ))}
        </ul>
      </Section>
    </div>
  );
}

function InOrOutList<T extends InOrOut>({ title, path, testId }: { title: string; path: string; testId: string }) {
  const list = usePage<T>(path, anyOpen);
  useNews(list.data?.items);
  return (
    <Section title={title} testId={testId} actions={<Refresh list={list} testId={`${testId}-refresh`} />}>
      <ErrorBanner error={list.error} testId={`${testId}-error`} />
      <ListState list={list} empty="None yet." />
      <ul className="divide-y">{list.data?.items.map((item) => <FundingRow key={item.id} item={item} />)}</ul>
      <Pager list={list} testId={testId} />
    </Section>
  );
}
