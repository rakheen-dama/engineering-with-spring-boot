import { useRef, useState } from "react";
import { Armchair, Sparkles, Users } from "lucide-react";
import { Button } from "@/components/ui/button";
import { ApiError, get, post, type Fact } from "@/app/api";
import { useApp, useFacts, usePolling } from "@/app/context";
import { Empty, ErrorBanner, Section } from "@/app/components";
import { time } from "@/app/format";
import { go } from "@/app/hash";
import { SeatGrid, SeatLegend } from "@/app/SeatGrid";
import type { EventPage, OrderResult, Seat } from "@/app/types";

// One event: the live seat map, and the three ways to take a hold. The map is a picture of two seconds ago at most;
// whether a seat is free is decided by the server when you press Hold.

export function EventScreen({ id }: { id: string }) {
  const { buyer, meta } = useApp();
  const limit = meta?.limit ?? 4;
  const [page, setPage] = useState<EventPage | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [selected, setSelected] = useState<string[]>([]);
  const [changed, setChanged] = useState<Set<string>>(new Set());
  const [together, setTogether] = useState(2);
  const [standing, setStanding] = useState(1);
  const [extra, setExtra] = useState(0);
  const [refusal, setRefusal] = useState<{ about: string; text: string } | null>(null);
  const [facts, setFacts] = useState<Fact[]>([]);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);
  const before = useRef<Map<string, string>>(new Map());

  async function load() {
    try {
      const next = await get<EventPage>(`/api/events/${id}?buyer=${buyer}`, { background: true });
      const states = new Map(next.seats.map((s) => [s.label, s.state]));
      setChanged(new Set(before.current.size === 0 ? [] : next.seats.filter((s) => before.current.get(s.label) !== s.state).map((s) => s.label)));
      before.current = states;
      setPage(next);
      setError(null);
    } catch (e) {
      setError(e);
    }
  }
  usePolling(load, 2000, [id, buyer]);

  useFacts(
    facts.length > 0 ? facts
      : page?.you ? [{ key: "limit", text: `your limit: ${page.you.paid + page.you.held} of ${page.you.limit} (${page.you.paid} paid, ${page.you.held} on hold)` }]
        : [],
  );

  async function hold(about: string, request: { seats?: string[]; bestAvailable?: number; standing?: number }) {
    if (inFlight.current) return; // a double click must not ask twice
    inFlight.current = true;
    setBusy(true);
    setRefusal(null);
    try {
      const result = await post<OrderResult>(`/api/events/${id}/holds`, { buyer, ...request });
      sessionStorage.setItem(`facts-${result.order.id}`, JSON.stringify(result.facts)); // shown on Checkout
      go("checkout", { order: result.order.id });
    } catch (e) {
      const problem = e instanceof ApiError ? e.problem : {};
      setRefusal({ about, text: e instanceof ApiError ? e.detail : String(e) });
      setFacts(problem.facts ?? []);
      if (problem.seats) setSelected((s) => s.filter((label) => !problem.seats!.includes(label)));
      load();
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  function toggle(seat: Seat) {
    if (selected.includes(seat.label)) setSelected(selected.filter((l) => l !== seat.label));
    else if (seat.state !== "sold" && seat.state !== "held-by-you" && selected.length < limit) setSelected([...selected, seat.label]);
  }

  if (!page) return error ? <ErrorBanner error={error} /> : <Empty>Loading…</Empty>;
  const { event, you } = page;
  const Refusal = ({ about }: { about: string }) =>
    refusal?.about === about ? (
      <p role="alert" data-testid="refusal" className="rounded-md border border-error/40 bg-error/10 px-3 py-2 text-sm text-error">{refusal.text}</p>
    ) : null;

  return (
    <div className="space-y-4">
      <ErrorBanner error={error} />
      <div className="flex flex-wrap items-baseline gap-x-5 gap-y-1">
        <h1 className="text-xl font-semibold" data-testid="event-title">{event.name}</h1>
        {event.seats > 0 && <span className="text-sm text-muted-foreground" data-testid="seats-left">{event.seatsLeft} of {event.seats} seats left</span>}
        {you && <span className="text-sm text-muted-foreground" data-testid="your-count">You have {you.paid + you.held} of {you.limit} tickets</span>}
        {meta?.demoCrowd && <a className="ml-auto text-sm text-primary hover:underline" href={`#/crowd?event=${event.id}`}>Send a crowd…</a>}
      </div>
      {you?.holds.map((h) => (
        <a key={h.id} href={`#/checkout?order=${h.id}`} data-testid="open-hold" className="block rounded-md border border-primary/40 bg-primary/10 px-3 py-2 text-sm hover:bg-primary/15">
          You are holding {[...h.seats, ...(h.standing ? [`${h.standing} standing`] : [])].join(", ")} until {time(h.expiresAt)}. <span className="font-medium underline">Go to checkout</span>
        </a>
      ))}
      <div className="grid items-start gap-4 lg:grid-cols-[1fr_20rem]">
        {event.seats > 0 ? (
          <Section title="Seats" actions={<SeatLegend />}>
            <SeatGrid seats={page.seats} selected={selected} changed={changed} onToggle={toggle} />
          </Section>
        ) : (
          <Section title="Seats"><Empty>This event is standing only.</Empty></Section>
        )}
        <div className="space-y-4">
          {event.seats > 0 && (
            <>
              <Section title={<span className="flex items-center gap-1.5"><Armchair className="size-4" /> Pick your seats</span>}>
                <div className="space-y-3">
                  <p className="text-sm" data-testid="selection">{selected.length ? selected.join(", ") : `Click up to ${limit} seats on the map.`}</p>
                  {event.standing > 0 && <Quantity id="with-standing" label="Standing tickets with them" value={extra} from={0} to={limit} onChange={setExtra} />}
                  <Button className="w-full" data-testid="hold-seats" disabled={busy || selected.length === 0} onClick={() => hold("seats", { seats: selected, ...(event.standing > 0 && extra ? { standing: extra } : {}) })}>
                    Hold seats
                  </Button>
                  <Refusal about="seats" />
                </div>
              </Section>
              <Section title={<span className="flex items-center gap-1.5"><Sparkles className="size-4" /> Best available</span>}>
                <div className="space-y-3">
                  <Quantity id="together" label="Seats together" value={together} from={1} to={limit} onChange={setTogether} />
                  <Button className="w-full" variant="outline" data-testid="hold-best" disabled={busy} onClick={() => hold("best", { bestAvailable: together })}>
                    Hold the best {together}
                  </Button>
                  <Refusal about="best" />
                </div>
              </Section>
            </>
          )}
          {event.standing > 0 && (
            <Section title={<span className="flex items-center gap-1.5"><Users className="size-4" /> Standing</span>}>
              <div className="space-y-3">
                <p className="text-sm tabular-nums" data-testid="standing-left">left: {event.standingLeft} of {event.standing}</p>
                <Quantity id="standing-quantity" label="Tickets" value={standing} from={1} to={limit} onChange={setStanding} />
                <Button className="w-full" variant="outline" data-testid="hold-standing" disabled={busy} onClick={() => hold("standing", { standing })}>
                  Hold standing
                </Button>
                <Refusal about="standing" />
              </div>
            </Section>
          )}
        </div>
      </div>
    </div>
  );
}

function Quantity({ id, label, value, from, to, onChange }: { id: string; label: string; value: number; from: number; to: number; onChange: (n: number) => void }) {
  return (
    <label className="flex items-center justify-between gap-2 text-sm" htmlFor={id}>
      {label}
      <select id={id} data-testid={id} className="h-8 rounded-md border bg-background px-2 font-mono text-sm" value={value} onChange={(e) => onChange(Number(e.target.value))}>
        {Array.from({ length: to - from + 1 }, (_, i) => from + i).map((n) => <option key={n} value={n}>{n}</option>)}
      </select>
    </label>
  );
}
