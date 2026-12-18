import { X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Cell, Empty, ErrorBanner, ListState, Mono, Pager, Refresh, Section, StatusBadge, Table } from "@/app/components";
import { useData, usePage } from "@/app/context";
import { dateTime, plural, signed, words } from "@/app/format";
import { go, link, type Route } from "@/app/hash";
import type { Journal, LedgerSummary, OpenItem } from "@/app/types";
import { cn } from "@/lib/utils";

// Double entry: every journal has two legs that add up to zero, so every total is zero, always. What the network still
// owes shows as open items in its clearing account.

export function LedgerScreen({ route }: { route: Route }) {
  const reference = route.params.get("reference");
  const ledger = useData<LedgerSummary>("/api/operator/ledger");
  const items = usePage<OpenItem>("/api/operator/ledger/open-items", {});
  const journals = usePage<Journal>("/api/operator/ledger/journals", { reference, limit: 10 });

  return (
    <div className="space-y-4">
      <h1 className="sr-only">Ledger</h1>
      <ErrorBanner error={ledger.error || items.error || journals.error} />
      <Accounts ledger={ledger.data} failed={!!ledger.error} actions={<Refresh list={{ ...ledger, reload: async () => void (await Promise.all([ledger, items, journals].map((l) => l.reload()))) }} testId="ledger-refresh" />} />
      <div className="grid items-start gap-4 lg:grid-cols-2">
        <Section title="Open items in network receivable" testId="open-items">
          <p className="mb-3 text-xs text-muted-foreground">Above zero: booked, and not (fully) paid by the network yet. Below: paid for, and never booked. Oldest first.</p>
          <ListState list={items} testId="open-items-empty" empty="None: the network has paid for everything booked." />
          {!!items.data?.items.length && (
            <Table head={["Payment", "Amount", "Since"]}>
              {items.data.items.map((i) => (
                <tr key={`${i.reference} ${i.currency}`} data-testid="open-item" data-payment-id={i.paymentIntent ?? ""} data-reference={i.reference} data-amount={i.amount} className={cn(i.reference === reference && "bg-muted")}>
                  <Cell>
                    <Mono className="block">{i.paymentIntent ?? "none of ours"}</Mono>
                    <a className="font-mono text-xs break-all text-primary hover:underline" href={link("ledger", { reference: i.reference })}>{i.reference}</a>
                  </Cell>
                  <Cell testId="open-item-amount" className="font-medium whitespace-nowrap tabular-nums">{signed(i.amount, i.currency)}</Cell>
                  <Cell className="whitespace-nowrap tabular-nums">{dateTime(i.since)}</Cell>
                </tr>
              ))}
            </Table>
          )}
          <Pager list={items} testId="open-items" />
        </Section>
        <Section
          title={reference ? <>Journals of <Mono>{reference}</Mono></> : "Newest journals"}
          testId="journals"
          actions={reference && <Button size="sm" variant="outline" data-testid="all-journals" onClick={() => go("ledger")}><X /> Show all</Button>}
        >
          <ListState list={journals} empty={reference ? "None for this reference." : "Nothing has been booked yet."} />
          <ul className="space-y-3">{journals.data?.items.map((j) => <JournalCard key={j.id} journal={j} />)}</ul>
          <Pager list={journals} testId="journals" />
        </Section>
      </div>
    </div>
  );
}

function Accounts({ ledger, failed, actions }: { ledger: LedgerSummary | null; failed: boolean; actions: React.ReactNode }) {
  const accounts = [...new Set(ledger?.accounts.map((a) => a.account))];
  const balanced = ledger?.totals.every((t) => t.amount === 0);
  return (
    <Section
      title="Accounts"
      testId="accounts"
      actions={
        <>
          {ledger && <StatusBadge tone={balanced ? "ok" : "error"} testId="ledger-balanced" status={balanced ? "balanced" : "unbalanced"}>{balanced ? "adds up to zero" : "does not add up to zero"}</StatusBadge>}
          {actions}
        </>
      }
    >
      {!ledger ? <Empty>{failed ? "Can't be read right now." : "Loading…"}</Empty> : ledger.totals.length === 0 ? <Empty>Nothing has been booked yet.</Empty> : (
        <>
          <Table head={["Account", ...ledger.totals.map((t) => t.currency.toUpperCase())]}>
            {accounts.map((account) => (
              <tr key={account}>
                <th scope="row" className="py-1.5 pr-2 text-left font-normal">{words(account)}</th>
                {ledger.totals.map((t) => {
                  const amount = ledger.accounts.find((a) => a.account === account && a.currency === t.currency)?.amount ?? 0;
                  return <td key={t.currency} data-testid="account-amount" data-account={account} data-currency={t.currency} data-amount={amount} className="px-2 py-1.5 tabular-nums">{signed(amount, t.currency)}</td>;
                })}
              </tr>
            ))}
            <tr className="font-semibold">
              <th scope="row" className="py-1.5 pr-2 text-left">Total</th>
              {ledger.totals.map((t) => <td key={t.currency} data-testid="ledger-total" data-currency={t.currency} data-amount={t.amount} className={cn("px-2 py-1.5 tabular-nums", t.amount !== 0 && "text-error")}>{signed(t.amount, t.currency)}</td>)}
            </tr>
          </Table>
          <p className="mt-3 text-xs text-muted-foreground">
            Debits are positive, credits negative. <span data-testid="journal-count" data-count={ledger.journals}>{plural(ledger.journals, "journal")} posted.</span>
          </p>
        </>
      )}
    </Section>
  );
}

function JournalCard({ journal: j }: { journal: Journal }) {
  const sum = j.entries.reduce((total, e) => total + e.amount, 0);
  return (
    <li data-testid="journal" data-journal-id={j.id} data-reference={j.reference} className="rounded-md border p-3">
      <p className="flex flex-wrap justify-between gap-2 text-sm">
        <span className="font-medium">Journal {j.id}, {j.kind}</span>
        <span className="text-xs text-muted-foreground tabular-nums">{dateTime(j.postedAt)}</span>
      </p>
      <a className="font-mono text-xs break-all text-primary hover:underline" href={link("ledger", { reference: j.reference })}>{j.reference}</a>
      <table className="mt-2 w-full text-sm">
        <tbody>
          {j.entries.map((e, i) => (
            <tr key={i} data-testid="journal-leg">
              <td className="py-0.5">{words(e.account)}</td>
              <td className="py-0.5 text-right tabular-nums">{signed(e.amount, j.currency)}</td>
            </tr>
          ))}
          <tr className="border-t">
            <td className="py-0.5 text-muted-foreground">sum</td>
            <td className={cn("py-0.5 text-right tabular-nums", sum !== 0 && "text-error")}>{signed(sum, j.currency)}</td>
          </tr>
        </tbody>
      </table>
    </li>
  );
}
