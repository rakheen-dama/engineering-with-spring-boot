import { useState, type ReactNode } from "react";
import { BookCheck, Check, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { ApiError, post } from "@/app/api";
import { Cell, Empty, ErrorBanner, KeyValue, Money, Mono, Refresh, Section, StatusBadge, Table } from "@/app/components";
import { useAction, useData, type Loaded } from "@/app/context";
import { dateTime, plural } from "@/app/format";
import type { Tone } from "@/app/story";
import type { Difference, Found, LedgerCheck, NetworkCheck } from "@/app/types";
import { cn } from "@/lib/utils";

// The finance operator's screen: does every movement add up, does the money on hold match, and do we agree with the
// network. It only looks: nothing here moves or corrects money.

type Books<T> = { check: T | null };
type NetworkBooks = Books<NetworkCheck> & { needsPerson: Difference[] };

const isRunning = (e: unknown) => e instanceof ApiError && e.code === "check-running";
const isForbidden = (e: unknown) => e instanceof ApiError && e.status === 403;

export function BooksScreen() {
  // Somebody else's check, or the one on the schedule, is under way: read until its result is there.
  const [awaited, setAwaited] = useState<{ ledger: number | null; network: number | null }>({ ledger: null, network: null });
  const ledger = useData<Books<LedgerCheck>>("/api/books/ledger", (b) => (awaited.ledger !== null && (b.check?.id ?? 0) <= awaited.ledger ? 1500 : null));
  const network = useData<NetworkBooks>("/api/books/network", (b) => (awaited.network !== null && (b.check?.id ?? 0) <= awaited.network ? 1500 : null));
  const ledgerNow = useAction();
  const networkNow = useAction();
  const busy = ledgerNow.busy || networkNow.busy;

  if (isForbidden(ledger.error) || isForbidden(network.error)) {
    return <ErrorBanner error={isForbidden(ledger.error) ? ledger.error : network.error} what="Only the finance operator sees the books" testId="books-error" />;
  }

  const checkNow = () => {
    const before = { ledger: ledger.data?.check?.id ?? 0, network: network.data?.check?.id ?? 0 };
    setAwaited({ ledger: null, network: null });
    const ask = (which: "ledger" | "network", list: Loaded<unknown>) => async () => {
      try {
        await post(`/api/books/${which}`);
      } catch (e) {
        if (isRunning(e)) setAwaited((a) => ({ ...a, [which]: before[which] }));
        throw e;
      } finally {
        setTimeout(() => list.reload(true)); // once `awaited` is in place
      }
    };
    ledgerNow.run(ask("ledger", ledger));
    networkNow.run(ask("network", network));
  };

  const l = ledger.data?.check ?? null;
  const n = network.data?.check ?? null;
  return (
    <div className="space-y-4" data-testid="books" data-busy={busy}>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-lg font-semibold">Books</h1>
        <span className="flex items-center gap-3">
          <span className="text-xs text-muted-foreground">Checked every 10 minutes, and whenever you ask.</span>
          <Button data-testid="check-now" disabled={busy} onClick={checkNow}><BookCheck /> {busy ? "Checking…" : "Check now"}</Button>
        </span>
      </div>
      <CheckTrouble error={ledgerNow.error} what="The ledger" testId="ledger-check-error" />
      <CheckTrouble error={networkNow.error} what="The comparison with the network" testId="network-check-error" />

      <Question
        title="Does every movement add up?"
        testId="question-ledger"
        check={l}
        list={ledger}
        answer={l && l.addsUp}
        asked="Every entry was read, in one snapshot."
      >
        {l && (
          <KeyValue
            rows={[
              ["Movements out of balance", <FoundIds key="o" found={l.outOfBalance} testId="out-of-balance" />],
              ["Balances that differ from their entries", <FoundIds key="d" found={l.differing} testId="differing" />],
              ["All balances together", <Money key="t" cents={l.total} testId="total" />],
              ["Movements checked", <span key="m" data-testid="movements-checked" className="tabular-nums">{l.movements.toLocaleString("en-US")}</span>],
            ]}
          />
        )}
      </Question>

      <Question title="Does the money on hold match the open cash-outs?" testId="question-on-hold" check={n} list={network} answer={n && n.onHold.ledger === n.onHold.openCashOuts}>
        {n && (
          <KeyValue
            rows={[
              ["On hold in the ledger", <Money key="l" cents={n.onHold.ledger} testId="on-hold-ledger" />],
              ["Cash-outs that haven't ended", <Money key="c" cents={n.onHold.openCashOuts} testId="on-hold-cash-outs" />],
            ]}
          />
        )}
      </Question>

      <Question title="Do we agree with the network?" testId="question-network" check={n} list={network} answer={n && n.unexplained === 0}>
        {n && (
          <div className="space-y-4">
            <Table head={["", "There", "Here"]}>
              <tr><Cell>Charged to cards, credited to wallets</Cell><Cell><Money cents={n.charged.there} testId="charged-there" /></Cell><Cell><Money cents={n.charged.here} testId="charged-here" /></Cell></tr>
              <tr><Cell>Paid out to banks</Cell><Cell><Money cents={n.paidOut.there} testId="paid-out-there" /></Cell><Cell><Money cents={n.paidOut.here} testId="paid-out-here" /></Cell></tr>
            </Table>
            <p className="text-sm">Unexplained: <Money cents={n.unexplained} testId="unexplained" className="font-medium" /> <span className="text-muted-foreground">(must be 0.00: every other difference has a name below)</span></p>
            {n.differences.length > 0 ? <Differences items={n.differences} testId="difference" /> : <p className="text-sm text-muted-foreground">No differences at all.</p>}
          </div>
        )}
      </Question>

      <div className="grid items-start gap-4 lg:grid-cols-2">
        <Section title="Needs a person, now" testId="needs-person" actions={<Refresh list={network} testId="network-refresh" />}>
          {!network.data && <Empty>{network.error ? "Can't be read right now." : "Loading…"}</Empty>}
          {network.data?.needsPerson.length === 0 && <Empty testId="needs-person-none">Nothing.</Empty>}
          {!!network.data?.needsPerson.length && (
            <>
              <Differences items={network.data.needsPerson} testId="needs-person-row" />
              <p className="mt-3 text-xs text-muted-foreground">Pennywell books none of these by itself, and there is no button to correct them yet.</p>
            </>
          )}
        </Section>
        <Section title="The wallet's own accounts" testId="own-accounts">
          {!l && <Empty>{ledger.error ? "Can't be read right now." : ledger.data ? "Not checked yet." : "Loading…"}</Empty>}
          {l && (
            <KeyValue
              rows={[
                ...l.accounts.map((a): [string, ReactNode] => [a.name, <Money key={a.name} cents={a.balance} testId="own-account" />]),
                ["What people and shops have", <Money key="p" cents={l.peopleHold} testId="people-hold" />],
              ]}
            />
          )}
        </Section>
      </div>
    </div>
  );
}

function CheckTrouble({ error, what, testId }: { error: unknown; what: string; testId: string }) {
  if (isRunning(error)) return <p role="status" data-testid={testId} data-code="check-running" className="rounded-md border border-info/40 bg-info/10 px-3 py-2 text-sm">{what} was being checked already. The result appears here when it is there.</p>;
  return <ErrorBanner error={error} what={what} testId={testId} />;
}

function Question({ title, testId, check, list, answer, asked, children }: { title: string; testId: string; check: LedgerCheck | NetworkCheck | null; list: Loaded<unknown>; answer: boolean | null; asked?: string; children: ReactNode }) {
  return (
    <section data-testid={testId} data-answer={answer === null ? undefined : answer ? "yes" : "no"} data-check-id={check?.id} data-started-at={check?.startedAt} aria-label={title} className="rounded-lg border bg-card">
      <header className="flex flex-wrap items-center justify-between gap-2 border-b px-4 py-2.5">
        <h2 className="text-sm font-semibold">{title}</h2>
        {answer !== null && (
          <span className={cn("inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 text-sm font-semibold", answer ? "border-ok/40 bg-ok/10" : "border-error/50 bg-error/10")}>
            {answer ? <Check className="size-4 text-ok" aria-hidden /> : <X className="size-4 text-error" aria-hidden />} {answer ? "Yes" : "No"}
          </span>
        )}
      </header>
      <div className="space-y-3 p-4">
        <ErrorBanner error={list.error} testId={`${testId}-error`} />
        {!check && !list.error && <Empty>{list.data ? "Not checked yet. Press Check now." : "Loading…"}</Empty>}
        {children}
        {check && <p className="text-xs text-muted-foreground tabular-nums">Checked {dateTime(check.startedAt)}. {asked}</p>}
      </div>
    </section>
  );
}

function FoundIds({ found, testId }: { found: Found; testId: string }) {
  return (
    <span data-testid={testId} data-count={found.count}>
      <span className="tabular-nums">{found.count.toLocaleString("en-US")}</span>
      {found.count > 0 && (
        <details className="mt-1">
          <summary className="cursor-pointer text-xs">which{found.count > found.ids.length && `, the first ${plural(found.ids.length, "one")}`}</summary>
          <ul className="max-h-40 overflow-auto">{found.ids.map((id) => <li key={id}><Mono>{id}</Mono></li>)}</ul>
        </details>
      )}
    </span>
  );
}

const WHY: Record<Difference["why"], { word: string; tone: Tone }> = {
  in_progress: { word: "in progress", tone: "info" },
  needs_person: { word: "needs a person", tone: "warn" },
  unexplained: { word: "unexplained", tone: "error" },
};

function Differences({ items, testId }: { items: Difference[]; testId: string }) {
  return (
    <Table head={["What", "There", "Here", "Booked", "Why", "Since"]}>
      {items.map((d) => (
        <tr key={d.reference} data-testid={testId} data-reference={d.reference} data-why={d.why}>
          <Cell>{d.kind === "top_up" ? "Top-up" : "Cash-out"} <Mono className="block text-muted-foreground">{d.reference}</Mono></Cell>
          <Cell><Money cents={d.there} testId="there" /></Cell>
          <Cell><Money cents={d.here} testId="here" /></Cell>
          <Cell><Money cents={d.booked} testId="booked" /></Cell>
          <Cell><StatusBadge tone={WHY[d.why]?.tone ?? "pending"} status={d.why}>{WHY[d.why]?.word ?? d.why}</StatusBadge></Cell>
          <Cell className="text-xs tabular-nums">{dateTime(d.since)}</Cell>
        </tr>
      ))}
    </Table>
  );
}
