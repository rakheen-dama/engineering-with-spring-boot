import { useState } from "react";
import { Button } from "@/components/ui/button";
import { get } from "@/app/api";
import { useApp, useFacts, usePolling } from "@/app/context";
import { Empty, ErrorBanner, Mono, Section } from "@/app/components";
import { dateTime } from "@/app/format";
import type { Order } from "@/app/types";

// The buyer's paid orders and the tickets in them, newest first. The newest page is polled; older ones are added on
// request, so that however long the history, all of it can be reached.

const PAGE = 20;

export function TicketsScreen() {
  const { buyer } = useApp();
  const [orders, setOrders] = useState<Order[] | null>(null);
  const [more, setMore] = useState<boolean | null>(null); // whether older ones are left; null: not asked yet
  const [error, setError] = useState<unknown>(null);

  usePolling(async () => {
    try {
      const newest = await page();
      add(newest);
      setMore((m) => m ?? newest.length === PAGE);
      setError(null);
    } catch (e) {
      setError(e);
    }
  }, 3000, [buyer]);

  function page(before?: string): Promise<Order[]> {
    return get<Order[]>(`/api/orders?buyer=${buyer}&status=paid&limit=${PAGE}${before ? `&before=${before}` : ""}`, { background: !before });
  }
  /** A paid order stays paid, so pages only ever add. Ids are UUIDv7: in id order is in time order. */
  function add(some: Order[]) {
    setOrders((all) => [...new Map([...(all ?? []), ...some].map((o) => [o.id, o])).values()].sort((a, b) => (a.id < b.id ? 1 : -1)));
  }
  async function showOlder() {
    try {
      const next = await page(orders!.at(-1)!.id);
      add(next);
      setMore(next.length === PAGE);
    } catch (e) {
      setError(e);
    }
  }

  useFacts(orders?.length ? [{ key: "constraint", text: "a seat can have one ticket: a unique index on tickets(seat_id) refuses a second one, whatever the code does" }] : []);

  return (
    <div className="space-y-4">
      <ErrorBanner error={error} />
      <Section title={`${buyer}'s tickets`} testId="tickets">
        {orders?.length === 0 && <Empty>No tickets yet.</Empty>}
        <ul className="space-y-3">
          {orders?.map((o) => (
            <li key={o.id} data-testid="ticket-order" data-order-id={o.id} className="rounded-md border p-3">
              <div className="mb-2 flex flex-wrap items-baseline justify-between gap-2">
                <a className="font-medium hover:underline" href={`#/event?id=${o.eventId}`}>{o.eventName}</a>
                <a className="text-xs text-muted-foreground hover:underline" href={`#/checkout?order=${o.id}`}>paid {dateTime(o.finishedAt)}</a>
              </div>
              <ul className="flex flex-wrap gap-2">
                {o.tickets.map((t) => (
                  <li key={t.id} data-testid="ticket" data-ticket-id={t.id} className="rounded-md border border-dashed border-primary/50 bg-primary/5 px-3 py-1.5">
                    <div className="font-mono text-lg font-semibold" data-testid="ticket-seat">{t.seat ?? "Standing"}</div>
                    <Mono className="text-muted-foreground" title={t.id}>{t.id.slice(-8)}</Mono>
                  </li>
                ))}
              </ul>
            </li>
          ))}
        </ul>
        {more && (
          <div className="mt-3 text-center">
            <Button variant="outline" size="sm" data-testid="older-tickets" onClick={showOlder}>Show older tickets</Button>
          </div>
        )}
      </Section>
    </div>
  );
}
