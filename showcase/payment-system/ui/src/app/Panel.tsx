import { useEffect, useState } from "react";
import { ChevronDown, ChevronUp, ExternalLink } from "lucide-react";
import { onCalls, recentCalls } from "./api";
import { ErrorBanner, StatusBadge, type Tone } from "./components";
import { useApp, useData } from "./context";
import { bytes, time } from "./format";
import type { ChangeStream } from "./types";

// "Behind the scenes": what the backend just did. Closed by default. The last 20 API calls with their trace ids
// (linked to Jaeger), how the change stream is doing, and facts the screen's answers brought. Never secrets.

export function BehindTheScenes() {
  const { meta, facts } = useApp();
  const [open, setOpen] = useState(false);
  const [polling, setPolling] = useState(false);
  const [, setTick] = useState(0);
  useEffect(() => onCalls(() => setTick((t) => t + 1)), []);
  // Live refresh is hidden unless asked for; a failed call is always shown, whoever made it.
  const calls = recentCalls().filter((c) => polling || !c.background || c.status === null || c.status >= 400).slice(0, 20);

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
        <div className="grid max-h-[40vh] gap-4 overflow-auto border-t px-4 py-3 md:grid-cols-[2fr_1fr]">
          <div className="min-w-0">
            <div className="mb-2 flex items-center justify-between">
              <h2 className="text-xs font-semibold tracking-wide text-muted-foreground uppercase">Requests</h2>
              <label className="flex items-center gap-1.5 text-xs text-muted-foreground">
                <input type="checkbox" checked={polling} onChange={(e) => setPolling(e.target.checked)} /> include live refresh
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
            <ChangeStreamState />
            <div>
              <h2 className="mb-2 text-xs font-semibold tracking-wide text-muted-foreground uppercase">What the backend says</h2>
              {facts.length === 0 ? (
                <p className="text-xs text-muted-foreground">Nothing about this screen yet. Open a payment or a delivery to see what happened behind it.</p>
              ) : (
                <ul className="space-y-1.5 text-sm" data-testid="facts">
                  {facts.map((f, i) => <li key={i} data-testid={`fact-${f.key}`} className="rounded-md bg-muted px-2 py-1">{f.text}</li>)}
                </ul>
              )}
            </div>
          </div>
        </div>
      )}
    </aside>
  );
}

const streamTone: Record<ChangeStream["state"], Tone> = { starting: "info", streaming: "ok", down: "error" };

/** Asked while the panel is open: the stream is always in progress. */
function ChangeStreamState() {
  const stream = useData<ChangeStream>("/api/change-stream", () => 5000);
  return (
    <div data-testid="change-stream" data-state={stream.data?.state}>
      <h2 className="mb-2 text-xs font-semibold tracking-wide text-muted-foreground uppercase">Change stream</h2>
      <ErrorBanner error={stream.error} testId="change-stream-error" />
      {stream.data && (
        <div className="space-y-1.5 text-sm">
          <p className="flex flex-wrap items-center gap-2">
            <StatusBadge tone={streamTone[stream.data.state]} testId="change-stream-state" status={stream.data.state}>{stream.data.state}</StatusBadge>
            <span className="text-xs text-muted-foreground">
              {stream.data.waitingBytes === null ? "" : `${bytes(stream.data.waitingBytes)} waiting, `}checked {time(stream.data.checkedAt)}
            </span>
          </p>
          {stream.data.facts.map((f, i) => <p key={i} data-testid={`fact-${f.key}`} className="rounded-md bg-muted px-2 py-1">{f.text}</p>)}
        </div>
      )}
    </div>
  );
}
