import { useEffect, useRef } from "react";
import { ArrowLeft, ArrowRight, Ban, Check, CornerDownLeft } from "lucide-react";
import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription, AlertDialogFooter, AlertDialogHeader,
  AlertDialogTitle, AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { post } from "@/app/api";
import { AttemptBadge, CardText, changeTone, DeliveryBadge, PAYMENT_WORDS, PaymentBadge } from "@/app/badges";
import { Cell, CopyButton, Empty, ErrorBanner, KeyValue, Mono, Refresh, Section, StatusBadge, Table } from "@/app/components";
import { useAction, useApp, useData, useFacts } from "@/app/context";
import { dateTime, money, plural, time } from "@/app/format";
import { link } from "@/app/hash";
import type { Attempt, Delivery, History, Payment, PaymentStatus } from "@/app/types";
import { cn } from "@/lib/utils";

// One payment: where it is, every attempt, what the write-ahead log says happened, and whom we told. Three services
// answer; one that is down costs its own part only.

export function PaymentDetails({ id, onChange }: { id: string; onChange: () => void }) {
  const { toast } = useApp();
  const path = `/api/payments/${encodeURIComponent(id)}`;
  const payment = useData<Payment>(path, (p) => (p.status === "processing" ? 2000 : null));
  const p = payment.data;
  const exists = p !== null;
  const justMoved = () => !p || p.status === "processing" || Date.now() - Date.parse(p.updatedAt) < 15_000;
  const history = useData<History>(exists ? `${path}/history` : null, (h) => (p && behind(p, h) ? 2000 : null));
  const webhooks = useData<{ items: Delivery[] }>(exists ? `${path}/webhooks` : null, (w) => (justMoved() ? 2000 : nextRetry(w.items)));
  const cancel = useAction();

  // A payment that moved has new history and webhooks, and its row and the balance are out of date.
  const version = p && `${p.updatedAt} ${p.transactions.map((t) => t.updatedAt).join(" ")}`;
  const seen = useRef<string | null>(null);
  const { reload: reloadHistory } = history;
  const { reload: reloadWebhooks } = webhooks;
  useEffect(() => {
    if (version && seen.current && seen.current !== version) {
      reloadHistory(true);
      reloadWebhooks(true);
      onChange();
    }
    seen.current = version;
  }, [version, reloadHistory, reloadWebhooks, onChange]);
  const arrived = history.data?.items.length ?? null;
  const counted = useRef<number | null>(null);
  useEffect(() => {
    if (arrived !== null && counted.current !== null && arrived !== counted.current) onChange();
    counted.current = arrived;
  }, [arrived, onChange]);

  useFacts([...(p?.transactions.flatMap((t) => t.facts) ?? []), ...(history.data?.facts ?? []), ...(webhooks.data?.items.flatMap((d) => d.facts) ?? [])]);

  if (!p) {
    return (
      <Section title="Details" testId="payment-details">
        {payment.error ? <ErrorBanner error={payment.error} what="This payment" /> : <Empty>Loading…</Empty>}
      </Section>
    );
  }
  return (
    <div className="min-w-0 space-y-4" data-testid="payment-details" data-payment-id={p.id} data-status={p.status}>
      <Section
        title={<span className="tabular-nums" data-testid="details-amount">{money(p.amount, p.currency)}</span>}
        actions={
          <>
            <PaymentBadge status={p.status} testId="details-status" />
            {p.status === "requires_payment_method" && (
              <AlertDialog>
                <AlertDialogTrigger asChild>
                  <Button size="sm" variant="outline" data-testid="cancel-payment" disabled={cancel.busy}><Ban /> Cancel payment</Button>
                </AlertDialogTrigger>
                <AlertDialogContent>
                  <AlertDialogHeader>
                    <AlertDialogTitle>Cancel this payment?</AlertDialogTitle>
                    <AlertDialogDescription>It awaits a card, so no money has moved. A canceled payment can't be paid any more.</AlertDialogDescription>
                  </AlertDialogHeader>
                  <AlertDialogFooter>
                    <AlertDialogCancel>Keep it</AlertDialogCancel>
                    <AlertDialogAction
                      data-testid="cancel-confirm"
                      onClick={() =>
                        cancel.run(async () => {
                          try {
                            await post<Payment>(`${path}/cancel`);
                            toast("Payment canceled", "ok");
                          } finally {
                            payment.reload(); // refused means that it has moved on: show where it is
                          }
                        })
                      }
                    >
                      Cancel payment
                    </AlertDialogAction>
                  </AlertDialogFooter>
                </AlertDialogContent>
              </AlertDialog>
            )}
            <Refresh list={payment} testId="payment-refresh" />
          </>
        }
      >
        <div className="space-y-4">
          <ErrorBanner error={payment.error} />
          <ErrorBanner error={cancel.error} testId="cancel-error" />
          <StateStrip payment={p} />
          <KeyValue
            rows={[
              ["Payment", <span key="i" className="flex flex-wrap items-center gap-2"><Mono testId="details-id">{p.id}</Mono><CopyButton value={p.id} /></span>],
              ["Description", p.description ?? "–"],
              ["Created", dateTime(p.createdAt)],
              ["Last change", dateTime(p.updatedAt)],
            ]}
          />
        </div>
      </Section>
      <Attempts attempts={p.transactions} />
      <Section title="History, from the write-ahead log" testId="history" actions={<Refresh list={history} testId="history-refresh" />}>
        <ErrorBanner error={history.error} testId="history-error" />
        <HistoryList payment={p} history={history.data} failed={!!history.error} />
      </Section>
      <Section title="Webhooks sent about it" testId="payment-webhooks" actions={<Refresh list={webhooks} testId="webhooks-refresh" />}>
        <ErrorBanner error={webhooks.error} testId="webhooks-error" />
        <Webhooks items={webhooks.data?.items ?? null} failed={!!webhooks.error} />
      </Section>
    </div>
  );
}

/** Whether the log has yet to bring something the payment already shows. */
function behind(p: Payment, h: History): boolean {
  const last = (entityId: string) => h.items.filter((c) => c.entityId === entityId).at(-1)?.status;
  return last(p.id) !== p.status || p.transactions.some((t) => last(t.id) !== t.status);
}

const nextRetry = (items: Delivery[]) => {
  const next = items.flatMap((d) => (d.status === "pending" ? [d.nextAttemptAt ? Date.parse(d.nextAttemptAt) - Date.now() : 0] : []));
  return next.length ? Math.min(60_000, Math.max(2000, Math.min(...next) + 500)) : null;
};

/** awaiting card -> processing -> succeeded, with the current state marked by colour, icon and word. */
function StateStrip({ payment }: { payment: Payment }) {
  const steps: PaymentStatus[] = payment.status === "canceled" ? ["requires_payment_method", "canceled"] : ["requires_payment_method", "processing", "succeeded"];
  const current = steps.indexOf(payment.status);
  const failed = payment.transactions.filter((t) => t.status === "failed").length;
  return (
    <div data-testid="state-strip">
      <ol className="flex flex-wrap items-center gap-2" aria-label="states of the payment">
        {steps.map((step, i) => (
          <li key={step} className="flex items-center gap-2">
            {i > 0 && <ArrowRight className="size-4 text-muted-foreground" aria-hidden />}
            <span
              data-testid={`state-${step}`}
              aria-current={i === current ? "step" : undefined}
              className={cn(
                "inline-flex items-center gap-1.5 rounded-md border px-2.5 py-1 text-sm",
                i === current ? "border-primary bg-primary font-medium text-primary-foreground" : i < current ? "bg-muted" : "border-dashed text-muted-foreground",
              )}
            >
              {i < current && <Check className="size-3.5" aria-hidden />}
              {PAYMENT_WORDS[step]}
              {i === current && <span className="text-xs font-normal">now</span>}
              {i < current && <span className="sr-only">passed</span>}
            </span>
          </li>
        ))}
      </ol>
      {failed > 0 && (
        <p data-testid="state-back" className="mt-2 flex items-center gap-1.5 text-xs text-muted-foreground">
          <CornerDownLeft className="size-3.5" aria-hidden />
          Went back to awaiting card {failed === 1 ? "once" : `${failed} times`}
          {payment.lastError && payment.status === "requires_payment_method" ? `, last for ${payment.lastError}` : ""}.
        </p>
      )}
    </div>
  );
}

const SETTLED_BY: Record<NonNullable<Attempt["resolvedBy"]>, string> = {
  network: "network",
  vault: "vault (the network was not asked)",
  inquiry: "inquiry",
  settlement: "settlement file",
};

function Attempts({ attempts }: { attempts: Attempt[] }) {
  return (
    <Section title="Attempts" testId="attempts">
      {attempts.length === 0 ? <Empty>Nobody has tried to pay yet.</Empty> : (
        <Table head={["", "Outcome", "Settled by", "Card", "Started", "Reference"]}>
          {attempts.map((t, i) => (
            <tr key={t.id} data-testid="attempt" data-attempt-id={t.id} data-status={t.status}>
              <Cell className="text-muted-foreground tabular-nums">{i + 1}</Cell>
              <Cell><AttemptBadge attempt={t} /></Cell>
              <Cell testId="attempt-settled-by">{t.resolvedBy ? SETTLED_BY[t.resolvedBy] ?? t.resolvedBy : "nobody yet"}</Cell>
              <Cell><CardText card={t.card} testId="attempt-card" /></Cell>
              <Cell className="whitespace-nowrap tabular-nums">{time(t.createdAt)}</Cell>
              <Cell><Mono>{t.id}</Mono></Cell>
            </tr>
          ))}
        </Table>
      )}
    </Section>
  );
}

const OP: Record<string, string> = { c: "created", u: "changed", d: "deleted", r: "snapshot" };

function HistoryList({ payment, history, failed }: { payment: Payment; history: History | null; failed: boolean }) {
  if (!history) return <Empty>{failed ? "Can't be read right now." : "Loading…"}</Empty>;
  const waiting = behind(payment, history);
  return (
    <>
      {history.items.length > 0 && (
        <ol className="space-y-2 border-l pl-4">
          {history.items.map((c) => (
            <li key={`${c.entityId} ${c.lsn}`} data-testid="history-row" data-entity={c.entity} data-status={c.status ?? ""} className="relative text-sm">
              <span className="absolute top-1.5 -left-[1.3rem] size-2 rounded-full bg-border" aria-hidden />
              <span className="flex flex-wrap items-center gap-x-3 gap-y-1">
                <span className="text-xs text-muted-foreground tabular-nums">{time(c.committedAt)}</span>
                <span>{c.entity === "payment_intent" ? "payment" : "attempt"} {OP[c.op] ?? c.op}</span>
                <StatusBadge tone={changeTone(c.status)}>{c.entity === "payment_intent" && c.status ? PAYMENT_WORDS[c.status as PaymentStatus] ?? c.status : c.status ?? "gone"}</StatusBadge>
                <span className="font-mono text-xs text-muted-foreground" title="position in the write-ahead log">{c.lsn}</span>
              </span>
            </li>
          ))}
        </ol>
      )}
      {waiting && (
        <p role="status" data-testid="history-waiting" className={cn("flex items-center gap-2 text-sm", history.items.length ? "mt-3" : "justify-center py-4")}>
          <ArrowLeft className="size-4 text-muted-foreground" aria-hidden />
          {history.items.length ? "The newest change has not arrived yet." : "Not arrived yet. The payment is safe: its history follows once the change stream catches up."}
        </p>
      )}
    </>
  );
}

function Webhooks({ items, failed }: { items: Delivery[] | null; failed: boolean }) {
  if (!items) return <Empty>{failed ? "Can't be read right now." : "Loading…"}</Empty>;
  if (items.length === 0) return <Empty>None so far.</Empty>;
  return (
    <Table head={["Event", "Status", "Attempts", "Next try"]}>
      {items.map((d) => (
        <tr key={d.id} data-testid="payment-webhook" data-type={d.type} data-status={d.status}>
          <Cell><a className="font-mono text-xs text-primary hover:underline" href={link("developers", { delivery: d.id })}>{d.type}</a></Cell>
          <Cell><DeliveryBadge delivery={d} /></Cell>
          <Cell className="whitespace-nowrap">{plural(d.attempts, "attempt")} of {d.maxAttempts}{d.lastError && d.status !== "delivered" ? `, last: ${d.lastError}` : ""}</Cell>
          <Cell className="tabular-nums">{d.status === "pending" ? time(d.nextAttemptAt) : "–"}</Cell>
        </tr>
      ))}
    </Table>
  );
}
