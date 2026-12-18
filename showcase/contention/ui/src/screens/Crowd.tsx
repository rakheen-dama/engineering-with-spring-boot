import { useEffect, useRef, useState } from "react";
import { Megaphone } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { get, post } from "@/app/api";
import { useFacts } from "@/app/context";
import { Empty, ErrorBanner, Section, StatusBadge, type Tone } from "@/app/components";
import { go, type Route } from "@/app/hash";
import type { EventSummary, Run, Scenario, Stats } from "@/app/types";

// The demo crowd: simulated buyers, outside the product. It says what each buyer was told; then the database is asked
// what is true.

interface Shape {
  label: string;
  what: string;
  buyers: number;
  unit: string;
  pay: boolean;
  quantity?: string;
  quantityDefault?: number;
}
const SCENARIOS: Record<Scenario, Shape> = {
  "same-seat": { label: "Same seat", what: "Everybody wants one and the same seat.", buyers: 50, unit: "Buyers", pay: false },
  "whole-event": { label: "Whole event", what: "Each buyer wants one seat at random, anywhere on the map.", buyers: 1000, unit: "Buyers", pay: true },
  groups: { label: "Groups together", what: "Each group wants seats next to each other.", buyers: 60, unit: "Groups", pay: false, quantity: "Seats together", quantityDefault: 4 },
  "standing-rush": { label: "Standing rush", what: "Everybody wants standing tickets.", buyers: 50, unit: "Buyers", pay: true, quantity: "Tickets each", quantityDefault: 1 },
  "many-tabs": { label: "One customer, many tabs", what: "One customer, every tab a different seat.", buyers: 20, unit: "Tabs", pay: false },
};
const TOLD: [keyof Run["told"], string, Tone][] = [
  ["held", "held", "ok"],
  ["taken", "taken", "info"],
  ["sold-out", "sold out", "pending"],
  ["limit-reached", "limit reached", "warn"],
  ["error", "error", "error"],
];

export function CrowdScreen({ route }: { route: Route }) {
  const [events, setEvents] = useState<EventSummary[]>([]);
  const eventId = route.params.get("event") ?? (events[0] ? String(events[0].id) : "");
  const [scenario, setScenario] = useState<Scenario>("same-seat");
  const shape = SCENARIOS[scenario];
  const [buyers, setBuyers] = useState(String(shape.buyers));
  const [quantity, setQuantity] = useState("4");
  const [seat, setSeat] = useState("A5");
  const [customer, setCustomer] = useState("carol");
  const [pay, setPay] = useState(shape.pay);
  const [run, setRun] = useState<Run | null>(null);
  const [stats, setStats] = useState<Stats | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  useEffect(() => {
    get<EventSummary[]>("/api/events", { background: true }).then(setEvents).catch(setError);
  }, []);

  function choose(next: Scenario) {
    setScenario(next);
    setBuyers(String(SCENARIOS[next].buyers));
    setPay(SCENARIOS[next].pay);
    setQuantity(String(SCENARIOS[next].quantityDefault ?? 1));
  }

  async function start() {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setError(null);
    setStats(null);
    setRun(null);
    try {
      let current = await post<Run>("/api/demo-crowd/runs", {
        eventId: Number(eventId),
        scenario,
        buyers: Number(buyers),
        pay,
        ...(scenario === "same-seat" ? { seat: seat.trim().toUpperCase() } : {}),
        ...(shape.quantity ? { quantity: Number(quantity) } : {}),
        ...(scenario === "many-tabs" ? { customer } : {}),
      });
      setRun(current);
      while (!current.done) {
        await new Promise((r) => setTimeout(r, 300));
        current = await get<Run>(`/api/demo-crowd/runs/${current.id}`, { background: true });
        setRun(current);
      }
      setStats(await get<Stats>(`/api/events/${eventId}/stats${scenario === "many-tabs" ? `?buyer=${customer}` : ""}`));
    } catch (e) {
      setError(e);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  useFacts(stats ? [
    { key: "ledger", text: stats.ok ? "the books add up: tickets, seats, ledger, holds and pool agree" : `the books don't add up: ${stats.problems.join("; ")}` },
    ...(stats.standing.stock ? [{ key: "pool", text: `standing pool: ${stats.standing.pool} rows, never more than ${stats.standing.poolCap}; ledger ${stats.standing.onHand} of ${stats.standing.stock} on hand` }] : []),
  ] : []);

  const answered = run ? Object.values(run.told).reduce((a, b) => a + b, 0) : 0;
  const blocks = run?.results.filter((r) => r.seats.length > 1) ?? [];

  return (
    <div className="space-y-4">
      <p className="rounded-md border border-dashed px-3 py-2 text-sm text-muted-foreground" data-testid="crowd-notice">
        Demo: simulated buyers, outside the product. They buy through the same public API as everybody else.
      </p>
      <Section title={<span className="flex items-center gap-1.5"><Megaphone className="size-4" /> Send a crowd</span>} testId="crowd-form">
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            start();
          }}
        >
          <div className="flex flex-wrap items-end gap-4">
            <div className="space-y-1.5">
              <Label htmlFor="crowd-event">Event</Label>
              <select id="crowd-event" data-testid="crowd-event" className="h-8 max-w-72 rounded-md border bg-background px-2 text-sm" value={eventId} onChange={(e) => go("crowd", { event: e.target.value })}>
                {events.map((e) => <option key={e.id} value={e.id}>{e.name}</option>)}
              </select>
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="crowd-scenario">What they want</Label>
              <select id="crowd-scenario" data-testid="crowd-scenario" className="h-8 rounded-md border bg-background px-2 text-sm" value={scenario} onChange={(e) => choose(e.target.value as Scenario)}>
                {Object.entries(SCENARIOS).map(([key, s]) => <option key={key} value={key}>{s.label}</option>)}
              </select>
            </div>
            <Text id="crowd-buyers" label={shape.unit} value={buyers} onChange={setBuyers} />
            {scenario === "same-seat" && <Text id="crowd-seat" label="Seat" value={seat} onChange={setSeat} />}
            {shape.quantity && <Text id="crowd-quantity" label={shape.quantity} value={quantity} onChange={setQuantity} />}
            {scenario === "many-tabs" && <Text id="crowd-customer" label="Customer" value={customer} onChange={setCustomer} />}
            <label className="flex h-8 items-center gap-2 text-sm">
              <input type="checkbox" data-testid="crowd-pay" checked={pay} onChange={(e) => setPay(e.target.checked)} /> and pay at once
            </label>
            <Button type="submit" data-testid="crowd-run" disabled={busy || !eventId}>{busy ? "Running…" : "Open the doors"}</Button>
          </div>
          <p className="text-sm text-muted-foreground">{shape.what}</p>
          <ErrorBanner error={error} />
        </form>
      </Section>
      <div className="grid items-start gap-4 lg:grid-cols-2">
        <Section title="What the buyers were told" testId="crowd-told" actions={run && <StatusBadge tone={run.done ? "ok" : "info"} testId="crowd-status">{run.done ? "done" : "running"}</StatusBadge>}>
          {!run ? <Empty>Nobody has come yet.</Empty> : (
            <div className="space-y-3">
              <p className="text-sm tabular-nums">{answered} of {run.buyers} answered</p>
              <ul className="grid grid-cols-2 gap-2 sm:grid-cols-3">
                {TOLD.map(([key, word, tone]) => (
                  <li key={key} className="rounded-md border p-2">
                    <div className="font-mono text-2xl tabular-nums" data-testid={`told-${key}`}>{run.told[key]}</div>
                    <StatusBadge tone={tone}>{word}</StatusBadge>
                  </li>
                ))}
                <li className="rounded-md border p-2">
                  <div className="font-mono text-2xl tabular-nums" data-testid="crowd-paid">{run.paid}</div>
                  <StatusBadge tone="ok">paid</StatusBadge>
                </li>
              </ul>
              {blocks.length > 0 && (
                <details>
                  <summary className="cursor-pointer text-sm text-muted-foreground">The {blocks.length} groups that got seats</summary>
                  <ul className="mt-2 grid max-h-60 grid-cols-2 gap-x-4 overflow-auto font-mono text-xs">
                    {blocks.map((b) => <li key={b.name} data-testid="crowd-block">{b.seats.join(" ")}</li>)}
                  </ul>
                </details>
              )}
            </div>
          )}
        </Section>
        <Section title="What the database holds" testId="crowd-truth" actions={stats && <StatusBadge tone={stats.ok ? "ok" : "error"} testId="ledger-check">{stats.ok ? "the books add up" : "the books don't add up"}</StatusBadge>}>
          {!stats ? <Empty>Asked once everybody has been told.</Empty> : (
            <div className="space-y-3 text-sm">
              {!stats.ok && <ul className="list-disc pl-5 text-error">{stats.problems.map((p) => <li key={p}>{p}</li>)}</ul>}
              <dl className="grid grid-cols-[1fr_auto] gap-y-1.5 tabular-nums">
                {stats.seats.total > 0 && (
                  <>
                    <Row label="seats sold" id="db-sold" value={stats.seats.sold} />
                    <Row label="seats sold twice" id="db-sold-twice" value={stats.seats.soldTwice} />
                    <Row label="seats on hold" id="db-held" value={stats.seats.held} />
                    <Row label="seats free" id="db-available" value={stats.seats.available} />
                  </>
                )}
                {stats.standing.stock > 0 && (
                  <>
                    <Row label="standing tickets sold, of the stock" id="db-standing" value={`${stats.standing.tickets} of ${stats.standing.stock}`} />
                    <Row label="standing on hold" id="db-standing-held" value={stats.standing.held} />
                    <Row label="left in the ledger" id="db-on-hand" value={stats.standing.onHand} />
                    <Row label="rows in the pool, of its cap" id="db-pool" value={`${stats.standing.pool} of ${stats.standing.poolCap}`} />
                  </>
                )}
                <Row label="orders on hold" id="db-held-orders" value={stats.orders.heldOrders} />
                <Row label="tickets issued" id="db-tickets" value={stats.orders.tickets} />
                {stats.buyer && <Row label={`${stats.buyer.buyer} has, paid or on hold`} id="db-customer" value={`${stats.buyer.paid + stats.buyer.held} of ${stats.buyer.limit}`} />}
              </dl>
              <a className="text-primary hover:underline" href={`#/event?id=${stats.eventId}`}>See the map</a>
            </div>
          )}
        </Section>
      </div>
    </div>
  );
}

function Row({ label, id, value }: { label: string; id: string; value: number | string }) {
  return (
    <>
      <dt className="text-muted-foreground">{label}</dt>
      <dd className="text-right font-mono" data-testid={id}>{value}</dd>
    </>
  );
}

function Text({ id, label, value, onChange }: { id: string; label: string; value: string; onChange: (v: string) => void }) {
  return (
    <div className="space-y-1.5">
      <Label htmlFor={id}>{label}</Label>
      <Input id={id} data-testid={id} className="w-28" value={value} onChange={(e) => onChange(e.target.value)} />
    </div>
  );
}
