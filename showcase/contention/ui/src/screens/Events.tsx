import { useRef, useState } from "react";
import { CalendarPlus } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { ApiError, get, post } from "@/app/api";
import { useApp, useFacts, usePolling } from "@/app/context";
import { Empty, ErrorBanner, Section } from "@/app/components";
import { time } from "@/app/format";
import { go } from "@/app/hash";
import type { EventSummary } from "@/app/types";

// The events and what is left of them; organisers create new ones here.

export function EventsScreen() {
  const [events, setEvents] = useState<EventSummary[] | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [creating, setCreating] = useState(false);

  usePolling(async () => {
    try {
      setEvents(await get<EventSummary[]>("/api/events", { background: true }));
      setError(null);
    } catch (e) {
      setError(e);
    }
  }, 4000, []);

  useFacts(events?.length ? [{ key: "counts", text: "seats left are counted from the seat rows; there is no counter for every sale to queue on" }] : []);

  return (
    <div className="space-y-4">
      <ErrorBanner error={error} />
      {creating && <CreateEvent onClose={() => setCreating(false)} />}
      <Section
        title="Events"
        testId="events"
        actions={
          <Button size="sm" data-testid="create-event" aria-expanded={creating} onClick={() => setCreating((c) => !c)}>
            <CalendarPlus /> Create event
          </Button>
        }
      >
        {events?.length === 0 && <Empty>No events yet. Create the first one.</Empty>}
        {events === null && !error && <Empty>Loading…</Empty>}
        <ul className="divide-y">
          {events?.map((e) => (
            <li key={e.id}>
              <a
                href={`#/event?id=${e.id}`}
                data-testid="event-row"
                data-event-id={e.id}
                className="flex flex-wrap items-center justify-between gap-x-6 gap-y-1 rounded-md px-2 py-3 hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring"
              >
                <span>
                  <span className="font-medium" data-testid="event-name">{e.name}</span>
                  <span className="ml-3 text-xs text-muted-foreground" data-testid="event-size">{e.seats} seats, {e.standing} standing</span>
                </span>
                <span className="flex gap-4 text-sm tabular-nums">
                  {e.seats > 0 && <span data-testid="seats-left">{e.seatsLeft} seats left</span>}
                  {e.standing > 0 && <span data-testid="standing-left">{e.standingLeft} standing left</span>}
                  <span className="text-xs text-muted-foreground">on sale since {time(e.createdAt)}</span>
                </span>
              </a>
            </li>
          ))}
        </ul>
      </Section>
    </div>
  );
}

/** An empty field is left out; anything else goes to the server as typed, which says what is wrong with it. */
const number = (raw: string) => (raw.trim() === "" ? null : Number.isFinite(Number(raw)) ? Number(raw) : raw);

function CreateEvent({ onClose }: { onClose: () => void }) {
  const { toast } = useApp();
  const [form, setForm] = useState({ name: "", rows: "10", seatsPerRow: "20", standing: "0" });
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false); // a double click must not create two events
  const problems = error instanceof ApiError ? (error.problem.errors ?? []) : [];

  async function create() {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    try {
      const event = await post<EventSummary>("/api/events", {
        name: form.name,
        rows: number(form.rows),
        seatsPerRow: number(form.seatsPerRow),
        standing: number(form.standing),
      });
      toast(`${event.name} is on sale`, "ok");
      onClose();
      go("event", { id: String(event.id) });
    } catch (e) {
      setError(e);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  const field = (key: keyof typeof form, label: string, hint: string, wide = false) => {
    const problem = problems.find((p) => p.field === key);
    return (
      <div className="space-y-1.5">
        <Label htmlFor={`event-${key}`}>{label}</Label>
        <Input
          id={`event-${key}`}
          data-testid={`event-${key}-input`}
          className={wide ? "w-64" : "w-32"}
          value={form[key]}
          aria-invalid={!!problem}
          aria-describedby={`event-${key}-hint`}
          onChange={(e) => setForm({ ...form, [key]: e.target.value })}
        />
        <p id={`event-${key}-hint`} className={`max-w-64 text-xs ${problem ? "text-error" : "text-muted-foreground"}`}>{problem?.message ?? hint}</p>
      </div>
    );
  };

  return (
    <Section title="New event" testId="create-event-form">
      <form
        className="space-y-3"
        onSubmit={(e) => {
          e.preventDefault();
          create();
        }}
      >
        <div className="flex flex-wrap items-start gap-4">
          {field("name", "Name", "up to 80 characters", true)}
          {field("rows", "Rows", "0 to 50")}
          {field("seatsPerRow", "Seats per row", "1 to 60")}
          {field("standing", "Standing tickets", "0 to 100,000")}
        </div>
        <ErrorBanner error={error} testId="create-event-error" />
        <div className="flex gap-2">
          <Button type="submit" data-testid="save-event" disabled={busy}>{busy ? "Creating…" : "Put on sale"}</Button>
          <Button type="button" variant="ghost" onClick={onClose}>Cancel</Button>
        </div>
      </form>
    </Section>
  );
}
