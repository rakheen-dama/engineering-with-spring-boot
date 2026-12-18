import { useCallback } from "react";
import { PAYMENT_WORDS, CardText, PaymentBadge } from "@/app/badges";
import { ErrorBanner, ListState, Mono, Pager, Refresh, Section, Select } from "@/app/components";
import { useData, usePage, type Loaded } from "@/app/context";
import { dateTime, money } from "@/app/format";
import { go, link, type Route } from "@/app/hash";
import type { Balance, PaymentRow } from "@/app/types";
import { cn } from "@/lib/utils";
import { PaymentDetails } from "@/screens/PaymentDetails";

// The merchant's payments: the list on the left, one payment on the right. Read again while anything is processing.

const FILTERS: [string, string][] = [["", "all"], ...Object.entries(PAYMENT_WORDS)];

export function PaymentsScreen({ route }: { route: Route }) {
  const status = route.params.get("status") ?? "";
  const selected = route.params.get("id");
  const list = usePage<PaymentRow>("/api/payments", { status }, (page) => (page.items.some((p) => p.status === "processing") ? 2000 : null));
  // The ledger follows the payments by a moment: keep reading while something moved just now.
  const moving = () => list.data?.items.some((p) => p.status === "processing" || Date.now() - Date.parse(p.updatedAt) < 15_000);
  const balance = useData<Balance>("/api/balance", () => (moving() ? 3000 : null));

  const { reload: reloadList } = list;
  const { reload: reloadBalance } = balance;
  const changed = useCallback(() => {
    reloadList(true);
    reloadBalance(true);
  }, [reloadList, reloadBalance]);

  return (
    <div className="space-y-4">
      <h1 className="sr-only">Payments</h1>
      <BalanceCard balance={balance} />
      <div className="grid items-start gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.3fr)]">
        <Section
          title="Payments"
          testId="payments"
          actions={
            <>
              <Select label="Status" testId="payments-filter" value={status} options={FILTERS} onChange={(v) => go("payments", { status: v, id: selected })} />
              <Refresh list={list} testId="payments-refresh" />
            </>
          }
        >
          <ErrorBanner error={list.error} testId="payments-error" />
          <ListState list={list} testId="payments-empty" empty={status ? "No payment has this status." : "No payments yet. Buy a mug in the demo shop to make one."} />
          <ul className="divide-y">
            {list.data?.items.map((p) => (
              <li key={p.id}>
                <a
                  href={link("payments", { status, id: p.id })}
                  data-testid="payment-row"
                  data-payment-id={p.id}
                  data-status={p.status}
                  aria-current={selected === p.id ? "true" : undefined}
                  className={cn("block rounded-md px-2 py-2.5 hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring", selected === p.id && "bg-muted")}
                >
                  <span className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
                    <span className="font-medium tabular-nums" data-testid="payment-amount">{money(p.amount, p.currency)}</span>
                    <PaymentBadge status={p.status} />
                  </span>
                  <span className="mt-1 flex flex-wrap items-center justify-between gap-x-3 gap-y-1 text-xs text-muted-foreground">
                    <CardText card={p.card} testId="payment-card" />
                    <span className="tabular-nums">{dateTime(p.createdAt)}</span>
                  </span>
                  <span className="mt-0.5 block truncate text-xs text-muted-foreground">
                    <Mono>{p.id}</Mono>{p.description && ` · ${p.description}`}
                  </span>
                </a>
              </li>
            ))}
          </ul>
          <Pager list={list} testId="payments" />
        </Section>
        {selected ? (
          <PaymentDetails key={selected} id={selected} onChange={changed} />
        ) : (
          <Section title="Details"><p className="py-6 text-center text-sm text-muted-foreground">Choose a payment.</p></Section>
        )}
      </div>
    </div>
  );
}

function BalanceCard({ balance }: { balance: Loaded<Balance> }) {
  return (
    <section aria-label="balance" data-testid="balance" className="flex flex-wrap items-center gap-x-6 gap-y-2 rounded-lg border bg-card px-4 py-3">
      <h2 className="text-sm text-muted-foreground">Copperbell owes you</h2>
      {balance.data?.available.map((b) => (
        <span key={b.currency} data-testid="balance-amount" data-currency={b.currency} data-amount={b.amount} className="text-lg font-semibold tabular-nums">
          {money(b.amount, b.currency)}
        </span>
      ))}
      {balance.data?.available.length === 0 && <span className="text-sm">nothing yet</span>}
      {!balance.data && !balance.error && <span className="text-sm text-muted-foreground">Loading…</span>}
      <ErrorBanner error={balance.error} testId="balance-error" />
    </section>
  );
}
