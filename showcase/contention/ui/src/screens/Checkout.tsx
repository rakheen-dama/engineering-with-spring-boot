import { useRef, useState } from "react";
import { CreditCard, Undo2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { ApiError, get, post, type Fact } from "@/app/api";
import { useApp, useFacts, useNow, usePolling } from "@/app/context";
import { Empty, ErrorBanner, KeyValue, Mono, Section, StatusBadge } from "@/app/components";
import { minutes, time } from "@/app/format";
import { go } from "@/app/hash";
import type { Order, OrderResult } from "@/app/types";

// One order being held: what it holds, how long for, and what to do with it. The deadline and the time left come
// from the database's clock (serverTime), not from this computer's.

const tone = { held: "info", paid: "ok", released: "pending", expired: "warn" } as const;

export function CheckoutScreen({ id }: { id: string }) {
  const { buyer, toast } = useApp();
  const [order, setOrder] = useState<Order | null>(null);
  const [clockOffset, setClockOffset] = useState(0);
  const [error, setError] = useState<unknown>(null);
  const [refusal, setRefusal] = useState<string | null>(null);
  const [facts, setFacts] = useState<Fact[]>(() => JSON.parse(sessionStorage.getItem(`facts-${id}`) ?? "[]"));
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);
  const now = useNow() + clockOffset;

  function show(o: Order) {
    setOrder(o);
    setClockOffset(new Date(o.serverTime).getTime() - Date.now());
  }
  usePolling(async () => {
    try {
      show(await get<Order>(`/api/orders/${id}?buyer=${buyer}`, { background: true }));
      setError(null);
    } catch (e) {
      setError(e);
      if (e instanceof ApiError && (e.status === 403 || e.status === 404)) setOrder(null);
    }
  }, 2000, [id, buyer]);

  useFacts(order ? [...facts, { key: "expires", text: `hold ${order.status === "held" ? "expires" : "was good until"} ${time(order.expiresAt)}, database clock` }] : []);

  async function step(action: "pay" | "release") {
    if (inFlight.current) return; // a double click sends one request (two would be harmless, too)
    inFlight.current = true;
    setBusy(true);
    setRefusal(null);
    try {
      const result = await post<OrderResult>(`/api/orders/${id}/${action}`, { buyer });
      show(result.order);
      setFacts(result.facts);
      if (action === "pay") {
        toast("Paid. Enjoy the show!", "ok");
        go("tickets");
      }
    } catch (e) {
      setRefusal(e instanceof ApiError ? e.detail : String(e));
      if (e instanceof ApiError) setFacts(e.problem.facts ?? []);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  if (!id) return <Empty>Nothing to check out. Hold some tickets first.</Empty>;
  if (!order) return error ? <ErrorBanner error={error} /> : <Empty>Loading…</Empty>;
  const left = (new Date(order.expiresAt).getTime() - now) / 1000;
  const status = order.status === "held" && left <= 0 ? "expired" : order.status;

  return (
    <div className="mx-auto max-w-2xl space-y-4">
      <ErrorBanner error={error} />
      <Section title="Checkout" testId="checkout" actions={<StatusBadge tone={tone[status]} testId="order-status">{status}</StatusBadge>}>
        <div className="space-y-5">
          {status === "held" && (
            <div className="text-center">
              <div className="font-mono text-5xl tabular-nums" role="timer" data-testid="countdown">{minutes(left)}</div>
              <p className="mt-1 text-sm text-muted-foreground">These tickets are yours until {time(order.expiresAt)}.</p>
            </div>
          )}
          {status === "expired" && (
            <p role="alert" data-testid="expired" className="rounded-md border border-warn/40 bg-warn/10 px-3 py-2 text-sm text-warn">
              Your hold expired at {time(order.expiresAt)}, the {order.seats.length ? "seats" : "tickets"} are back on sale.
            </p>
          )}
          {status === "released" && <p data-testid="released" className="rounded-md border px-3 py-2 text-sm">You gave this hold up. Everything is back on sale.</p>}
          {status === "paid" && <p data-testid="paid" className="rounded-md border border-ok/40 bg-ok/10 px-3 py-2 text-sm text-ok">Paid: {order.tickets.length} tickets issued. Paying again answers with the same tickets.</p>}
          <KeyValue
            rows={[
              ["Event", <a key="e" className="text-primary hover:underline" href={`#/event?id=${order.eventId}`}>{order.eventName}</a>],
              ["Seats", <span key="s" data-testid="checkout-seats">{order.seats.join(", ") || "none"}</span>],
              ["Standing", <span key="t" data-testid="checkout-standing">{order.standing}</span>],
              ["Buyer", order.buyer],
              ["Order", <Mono key="o" testId="order-id">{order.id}</Mono>],
            ]}
          />
          {refusal && <p role="alert" data-testid="refusal" className="rounded-md border border-error/40 bg-error/10 px-3 py-2 text-sm text-error">{refusal}</p>}
          <div className="flex gap-2">
            <Button data-testid="pay" disabled={busy || (status !== "held" && status !== "paid")} onClick={() => step("pay")}>
              <CreditCard /> {status === "paid" ? "Pay again" : "Pay"}
            </Button>
            <Button data-testid="release" variant="outline" disabled={busy || status !== "held"} onClick={() => step("release")}>
              <Undo2 /> Release
            </Button>
          </div>
          <p className="text-xs text-muted-foreground">Demo payment: no card is charged.</p>
        </div>
      </Section>
    </div>
  );
}
