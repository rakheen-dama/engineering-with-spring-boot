import { useEffect, useState } from "react";
import { ChevronDown, ChevronUp, ExternalLink } from "lucide-react";
import { onCalls, recentCalls } from "./api";
import { ErrorBanner, StatusBadge } from "./components";
import { useApp, useData } from "./context";
import { dateTime, plural } from "./format";
import type { Outbox } from "./types";

// "Behind the scenes": what the backend just did. Closed by default. The last 20 API calls with their trace ids
// (linked to Jaeger), how far behind the notifications are, and the facts this screen's answers brought.

const heading = "mb-2 text-xs font-semibold tracking-wide text-muted-foreground uppercase";

export function BehindTheScenes() {
  const { meta, acting, facts } = useApp();
  const [open, setOpen] = useState(false);
  const [all, setAll] = useState(false);
  const [, setTick] = useState(0);
  useEffect(() => onCalls(() => setTick((t) => t + 1)), []);
  // Live refresh is hidden unless asked for; a failed call is shown, whoever made it, unless its place says so already.
  const calls = recentCalls().filter((c) => all || (!c.quiet && (!c.background || c.status === null || c.status >= 400))).slice(0, 20);

  return (
    <aside aria-label="Behind the scenes" data-testid="behind-the-scenes" className="fixed inset-x-0 bottom-0 z-40 border-t bg-card shadow-[0_-4px_16px_rgba(0,0,0,0.06)]">
      <button
        type="button"
        data-testid="behind-the-scenes-toggle"
        aria-expanded={open}
        onClick={() => setOpen((o) => !o)}
        className="flex w-full items-center justify-between px-4 py-2 text-sm font-medium hover:bg-muted focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring"
      >
        <span className="truncate">
          Behind the scenes
          <span className="ml-2 text-xs font-normal text-muted-foreground">
            {calls[0] ? `last: ${calls[0].method} ${calls[0].path} → ${calls[0].status ?? "no answer"}` : "no calls yet"}
          </span>
        </span>
        {open ? <ChevronDown className="size-4" aria-hidden /> : <ChevronUp className="size-4" aria-hidden />}
      </button>
      {open && (
        <div tabIndex={0} role="group" aria-label="what happened" className="grid max-h-[40vh] gap-4 overflow-auto border-t px-4 py-3 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring md:grid-cols-[2fr_1fr]">
          <div className="min-w-0">
            <div className="mb-2 flex items-center justify-between">
              <h2 className={heading}>Requests</h2>
              <label className="flex items-center gap-1.5 text-xs text-muted-foreground">
                <input type="checkbox" checked={all} onChange={(e) => setAll(e.target.checked)} /> include live refresh
              </label>
            </div>
            <table className="w-full table-fixed text-xs" data-testid="request-log">
              <thead className="text-left text-muted-foreground">
                <tr>
                  <th className="w-16 py-1 pr-2 font-normal">method</th>
                  <th className="py-1 pr-2 font-normal">path</th>
                  <th className="w-14 py-1 pr-2 font-normal">status</th>
                  <th className="w-14 py-1 pr-2 font-normal">ms</th>
                  <th className="w-36 py-1 font-normal">trace</th>
                </tr>
              </thead>
              <tbody>
                {calls.map((c) => (
                  <tr key={c.id} className="border-t" data-testid="request-log-row">
                    <td className="py-1 pr-2 font-mono">{c.method}</td>
                    <td className="truncate py-1 pr-2 font-mono" title={c.path}>{c.path}</td>
                    <td className={`py-1 pr-2 font-mono ${c.status && c.status < 400 ? "text-ok" : "text-error"}`}>{c.status ?? "none"}</td>
                    <td className="py-1 pr-2 font-mono">{c.durationMs}</td>
                    <td className="py-1 font-mono">
                      {c.traceId && meta?.jaegerUrl ? (
                        <a data-testid="trace-link" className="inline-flex items-center gap-1 text-primary hover:underline" href={`${meta.jaegerUrl}/trace/${c.traceId}`} target="_blank" rel="noreferrer">
                          {c.traceId.slice(0, 12)}… <ExternalLink className="size-3" aria-hidden />
                        </a>
                      ) : (
                        c.traceId ?? "–"
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <div className="min-w-0 space-y-4">
            {acting?.role === "person" && <OutboxState />}
            <div>
              <h2 className={heading}>What the backend says</h2>
              {facts.length === 0 ? (
                <p className="text-xs text-muted-foreground">Nothing yet. Pay somebody, or open a payment, to see what happened behind it.</p>
              ) : (
                <ul className="space-y-1.5 text-sm" data-testid="facts">
                  {facts.map((f, i) => <li key={i} data-testid={`fact-${f.key}`} className="rounded-md bg-muted px-2 py-1 break-words">{f.text}</li>)}
                </ul>
              )}
            </div>
          </div>
        </div>
      )}
    </aside>
  );
}

/** Asked while the panel is open: whoever looks here wants to see it move. */
function OutboxState() {
  const outbox = useData<Outbox>("/api/outbox", () => 2000, { quiet: true });
  const waiting = outbox.data?.waiting ?? 0;
  return (
    <div data-testid="outbox" data-waiting={outbox.data?.waiting}>
      <h2 className={heading}>Notifications on their way</h2>
      <ErrorBanner error={outbox.error} testId="outbox-error" />
      {outbox.data && (
        <div className="space-y-1.5 text-sm">
          <p className="flex flex-wrap items-center gap-2">
            <StatusBadge tone={waiting ? "warn" : "ok"} testId="outbox-state">{waiting ? `${plural(waiting, "event")} waiting` : "none waiting"}</StatusBadge>
            {outbox.data.oldestAt && <span className="text-xs text-muted-foreground tabular-nums">the oldest since {dateTime(outbox.data.oldestAt)}</span>}
          </p>
          {outbox.data.facts.map((f, i) => <p key={i} data-testid={`fact-${f.key}`} className="rounded-md bg-muted px-2 py-1">{f.text}</p>)}
        </div>
      )}
    </div>
  );
}
