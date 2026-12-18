import { useRef, useState } from "react";
import { ArrowDownToLine, ArrowUpFromLine, CreditCard, Send } from "lucide-react";
import { Button } from "@/components/ui/button";
import type { Attempt } from "@/app/attempt";
import { Empty, ErrorBanner, Link, linkStyle, ListState, Money, Name, Pager, Refresh, Section, StatusBadge } from "@/app/components";
import { useApp, useData, useNews, usePage, type Loaded } from "@/app/context";
import { dateTime, money } from "@/app/format";
import { anyOpen, FundingRow } from "@/app/funding";
import { isOpen, movementSaid, waitsForPerson, type InOrOut } from "@/app/story";
import type { CashOut, Movement, Page, PaymentMethod, TopUp, Wallet } from "@/app/types";
import { MoneyForms, type FormName } from "@/screens/Forms";

// What somebody has, what they can do with it, and what has happened. Two services answer: when the one for cards and
// banks is down, the balance and paying people go on.

export function WalletScreen() {
  const { payment, topUp, cashOut } = useApp();
  const wallet = useData<Wallet>("/api/wallet");
  const methods = useData<{ items: PaymentMethod[] }>("/api/payment-methods");
  const topUps = useData<Page<TopUp>>("/api/top-ups", anyOpen);
  const cashOuts = useData<Page<CashOut>>("/api/cash-outs", anyOpen);
  useNews(topUps.data?.items);
  useNews(cashOuts.data?.items);
  const [form, setForm] = useState<FormName | null>(null);
  const opener = useRef<HTMLElement | null>(null);
  const show = (next: FormName | null) => {
    if (form === null) opener.current = document.activeElement as HTMLElement | null;
    if (next === "send") payment.open();
    if (next === "top-up") topUp.open();
    if (next === "cash-out") cashOut.open();
    setForm(next);
  };

  return (
    <div className="space-y-4">
      <Balance wallet={wallet} />
      <div className="flex flex-wrap gap-2">
        <Button size="lg" data-testid="send-open" onClick={() => show("send")}><Send /> Send money</Button>
        <Button size="lg" variant="outline" data-testid="top-up-open" onClick={() => show("top-up")}><ArrowDownToLine /> Top up</Button>
        <Button size="lg" variant="outline" data-testid="cash-out-open" onClick={() => show("cash-out")}><ArrowUpFromLine /> Cash out</Button>
        <Button size="lg" variant="outline" data-testid="link-open" onClick={() => show("link")}><CreditCard /> Link a card or bank</Button>
      </div>
      {form !== "send" && <LeftOpen what="payment" attempt={payment} show={() => show("send")} />}
      {form !== "top-up" && <LeftOpen what="top-up" attempt={topUp} show={() => show("top-up")} />}
      {form !== "cash-out" && <LeftOpen what="cash-out" attempt={cashOut} show={() => show("cash-out")} />}
      <div className="grid items-start gap-4 lg:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)]">
        <Activity />
        <Latest topUps={topUps} cashOuts={cashOuts} />
      </div>
      <MoneyForms open={form} show={show} methods={methods} opener={opener} />
    </div>
  );
}

function Balance({ wallet }: { wallet: Loaded<Wallet> }) {
  const w = wallet.data;
  return (
    <section aria-labelledby="whose" data-testid="wallet" data-handle={w?.handle} className="rounded-lg border bg-card p-5">
      <div className="flex items-start justify-between gap-3">
        <h1 id="whose" className="min-w-0 text-sm break-words text-muted-foreground">{w ? <><Name>{w.name}</Name> <span className="font-mono text-xs">@{w.handle}</span>{w.kind === "shop" && ", shop"}</> : "Your wallet"}</h1>
        <Refresh list={wallet} testId="wallet-refresh" />
      </div>
      <ErrorBanner error={wallet.error} testId="wallet-error" />
      {w ? (
        <dl className="mt-1 flex flex-wrap items-end gap-x-10 gap-y-2">
          <div>
            <dt className="text-xs text-muted-foreground">You have</dt>
            <dd><Money cents={w.balance} testId="balance" className="text-4xl font-semibold" /></dd>
          </div>
          <div>
            <dt className="text-xs text-muted-foreground">On hold for cash-outs, apart from it</dt>
            <dd><Money cents={w.onHold} testId="on-hold" className="text-xl" /></dd>
          </div>
        </dl>
      ) : (
        !wallet.error && <p className="mt-2 text-sm text-muted-foreground">Loading…</p>
      )}
    </section>
  );
}

/** A request whose form was closed before it had an answer, or before anybody saw the answer. */
function LeftOpen({ what, attempt, show }: { what: string; attempt: Pick<Attempt<{ amount: number }, unknown>, "phase" | "asked" | "error" | "seen" | "forget" | "kept">; show: () => void }) {
  if (!attempt.asked || attempt.seen) return null;
  const of = `${what} of ${money(attempt.asked.amount)}`;
  const says = {
    sending: `Your ${of} is being sent.`,
    unanswered: `We didn't get an answer to your ${of}. It may have been done: look at what is listed below, or send it again. It can't be paid twice.${attempt.kept ? "" : " Don't close or reload this page first: it can't keep this."}`,
    answered: `Your ${of} has been answered.`,
    filling: `Your ${of} was refused. ${attempt.error?.detail ?? ""}`,
  }[attempt.phase];
  return (
    <div role="status" data-testid={`${what}-left-open`} className="flex flex-wrap items-center gap-3 rounded-md border border-warn/50 bg-warn/10 px-3 py-2 text-sm">
      <span className="min-w-0 break-words">{says}</span>
      <span className="flex gap-2">
        <Button size="sm" variant="outline" data-testid={`${what}-resume`} onClick={show}>Open it</Button>
        {attempt.phase === "unanswered" && <Button size="sm" variant="ghost" data-testid={`${what}-forget`} onClick={attempt.forget}>I have looked, forget it</Button>}
      </span>
    </div>
  );
}

/** Whatever isn't settled, and the newest few. */
function Latest({ topUps, cashOuts }: { topUps: Loaded<Page<TopUp>>; cashOuts: Loaded<Page<CashOut>> }) {
  const all: InOrOut[] = [...(topUps.data?.items ?? []), ...(cashOuts.data?.items ?? [])].sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt));
  const shown = all.filter((item, i) => i < 3 || isOpen(item) || waitsForPerson(item));
  const error = topUps.error || cashOuts.error;
  return (
    <Section title="Money in and out" testId="latest" actions={<Link to="/money" className={`${linkStyle} text-sm`}>See all</Link>}>
      <ErrorBanner error={error} testId="latest-error" />
      {shown.length > 0 ? <ul className="divide-y">{shown.map((item) => <FundingRow key={item.id} item={item} />)}</ul> : !error && <Empty>{topUps.data && cashOuts.data ? "Nothing yet. Top up to begin." : "Loading…"}</Empty>}
    </Section>
  );
}

function Activity() {
  const list = usePage<Movement>("/api/movements");
  return (
    <Section title="Activity" testId="activity" actions={<Refresh list={list} testId="activity-refresh" />}>
      <ErrorBanner error={list.error} testId="activity-error" />
      <ListState list={list} testId="activity-empty" empty="Nothing has moved yet." />
      <ul className="divide-y">
        {list.data?.items.map((m) => <ActivityRow key={m.id} movement={m} />)}
      </ul>
      <Pager list={list} testId="activity" />
    </Section>
  );
}

function ActivityRow({ movement: m }: { movement: Movement }) {
  const { what, word, tone } = movementSaid(m);
  return (
    <li>
      <Link
        to={`/movements/${m.id}`}
        data-testid="movement-row"
        data-movement-id={m.id}
        data-kind={m.kind}
        data-reference={m.reference ?? undefined}
        className="block rounded-md px-2 py-2.5 text-sm hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring"
      >
        <span className="flex items-start justify-between gap-3">
          <span className="min-w-0 font-medium break-words">{what}</span>
          <Money cents={m.effect} sign testId="movement-effect" className="font-medium" />
        </span>
        <span className="mt-1 flex flex-wrap items-center justify-between gap-x-3 gap-y-1 text-xs text-muted-foreground">
          <span className="min-w-0 break-words tabular-nums">{dateTime(m.occurredAt)}{m.note && ` · “${m.note}”`}{m.effect === 0 && ` · ${money(m.amount)} that was on hold`}</span>
          <StatusBadge tone={tone} testId="movement-status">{word}</StatusBadge>
        </span>
      </Link>
    </li>
  );
}
