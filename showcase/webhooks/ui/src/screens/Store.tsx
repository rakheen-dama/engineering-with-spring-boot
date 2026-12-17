import { useRef, useState } from "react";
import { ShoppingCart, CreditCard, Truck, ListTree } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { ApiError, get, post } from "@/app/api";
import { useApp, useFacts, usePolling } from "@/app/context";
import { Empty, ErrorBanner, Mono, Section, StatusBadge } from "@/app/components";
import { money, short, time } from "@/app/format";
import { go } from "@/app/hash";
import type { Order } from "@/app/types";

// The store (orders-service): create, pay and ship orders. Each change writes its event to the outbox in the same
// transaction; the events are what the webhooks deliver.

const statusTone = { CREATED: "info", PAID: "ok", SHIPPED: "pending" } as const;

const MAX_CENTS = 10_000_000_000; // orders-service's @Max

/** Why the typed amount can't be sent, or null. Shown as typed, never rewritten into another number. */
function amountProblem(raw: string): string | null {
  const value = raw.trim();
  if (value === "") return "Enter an amount in cents.";
  if (!/^[0-9]+$/.test(value)) return "Whole cents only: digits, no decimals or signs.";
  if (Number(value) > MAX_CENTS) return `At most ${MAX_CENTS.toLocaleString()} cents.`;
  return null;
}

export function StoreScreen() {
  const { account, toast } = useApp();
  const [orders, setOrders] = useState<Order[] | null>(null);
  const [amount, setAmount] = useState("4200");
  const [error, setError] = useState<unknown>(null);
  const [last, setLast] = useState<Order & { event: string } | null>(null);
  // One change at a time: a double click must not create two orders. The ref guards before React re-renders.
  const [busy, setBusy] = useState<string | null>(null);
  const inFlight = useRef(false);
  const problem = amountProblem(amount);

  usePolling(
    async () => {
      try {
        setOrders(await get<Order[]>(`/api/accounts/${account}/orders?limit=50`, { background: true }));
        setError(null);
      } catch (e) {
        setError(e);
      }
    },
    3000,
    [account],
  );

  useFacts(
    last
      ? [
          { key: "outbox", text: `${last.event} (order v${last.version}) written to the outbox in the order's own transaction` },
          { key: "key", text: `sent to orders.events keyed by order id ${short(last.id)}: one order's events stay in order on one partition` },
        ]
      : [],
  );

  async function change(path: string, event: string) {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(path);
    try {
      const o = await post<Order>(path, path.endsWith("/orders") ? { amountCents: Number(amount.trim()) } : undefined);
      setLast({ ...o, event });
      setOrders((list) => [o, ...(list ?? []).filter((x) => x.id !== o.id)]);
      setError(null);
    } catch (e) {
      setError(e);
      toast(e instanceof ApiError ? e.detail : String(e), "error");
    } finally {
      inFlight.current = false;
      setBusy(null);
    }
  }

  return (
    <div className="space-y-4">
      <Section title="New order" testId="store-form">
        <form
          className="flex flex-wrap items-end gap-3"
          onSubmit={(e) => {
            e.preventDefault();
            if (!problem) change(`/api/accounts/${account}/orders`, "order.created");
          }}
        >
          <div className="space-y-1.5">
            <Label htmlFor="amount">Amount (cents)</Label>
            <Input
              id="amount"
              data-testid="order-amount"
              inputMode="numeric"
              className="w-40"
              value={amount}
              aria-invalid={problem !== null}
              aria-describedby="amount-problem"
              onChange={(e) => setAmount(e.target.value)}
            />
          </div>
          <span className="pb-2 text-sm text-muted-foreground">{problem ? "" : money(Number(amount.trim()))}</span>
          <Button type="submit" data-testid="create-order" disabled={problem !== null || busy !== null}>
            <ShoppingCart /> {busy?.endsWith("/orders") ? "Creating…" : "Create order"}
          </Button>
        </form>
        <p id="amount-problem" data-testid="order-amount-error" role="alert" className="mt-1.5 min-h-5 text-sm text-[var(--error)]">
          {amount !== "" && problem ? problem : ""}
        </p>
        <div className="mt-3">
          <ErrorBanner error={error} />
        </div>
      </Section>
      <Section title="Orders" testId="orders">
        {orders && orders.length === 0 && <Empty>No orders yet.</Empty>}
        <table className="w-full text-sm">
          <thead className="text-left text-xs text-muted-foreground">
            <tr>
              <th className="py-1.5 pr-3 font-normal">order</th>
              <th className="py-1.5 pr-3 font-normal">amount (cents)</th>
              <th className="py-1.5 pr-3 font-normal">status</th>
              <th className="py-1.5 pr-3 font-normal">version</th>
              <th className="py-1.5 pr-3 font-normal">created</th>
              <th className="py-1.5 font-normal" />
            </tr>
          </thead>
          <tbody>
            {orders?.map((o) => (
              <tr key={o.id} data-testid="order-row" data-order-id={o.id} data-status={o.status} className="border-t">
                <td className="py-2 pr-3"><Mono title={o.id}>{short(o.id)}</Mono></td>
                <td className="py-2 pr-3 font-mono" data-testid="order-amount-cell">{o.amountCents}</td>
                <td className="py-2 pr-3"><StatusBadge tone={statusTone[o.status]} testId="order-status">{o.status.toLowerCase()}</StatusBadge></td>
                <td className="py-2 pr-3" data-testid="order-version">v{o.version}</td>
                <td className="py-2 pr-3 text-xs text-muted-foreground">{time(o.createdAt)}</td>
                <td className="py-2 text-right whitespace-nowrap">
                  <span className="inline-flex gap-1.5">
                    <Button size="sm" variant="outline" data-testid="pay-order" disabled={o.status !== "CREATED" || busy !== null} onClick={() => change(`/api/accounts/${account}/orders/${o.id}/pay`, "order.paid")}>
                      <CreditCard /> Pay
                    </Button>
                    <Button size="sm" variant="outline" data-testid="ship-order" disabled={o.status !== "PAID" || busy !== null} onClick={() => change(`/api/accounts/${account}/orders/${o.id}/ship`, "order.shipped")}>
                      <Truck /> Ship
                    </Button>
                    <Button size="sm" variant="ghost" data-testid="order-deliveries" onClick={() => go("deliveries", { subject: o.id })}>
                      <ListTree /> Deliveries
                    </Button>
                  </span>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </Section>
    </div>
  );
}
