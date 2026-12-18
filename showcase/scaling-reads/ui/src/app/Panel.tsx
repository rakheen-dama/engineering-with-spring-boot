import { useEffect, useState } from "react";
import { ChevronUp, ChevronDown, ExternalLink } from "lucide-react";
import { onCalls, recentCalls } from "./api";
import { useApp } from "./context";

// "Behind the scenes": what the backend just did. Closed by default. The last 20 API calls with their trace ids
// (linked to Jaeger), and facts the current screen got from the backend. Never secrets.

export function BehindTheScenes() {
  const { meta, facts } = useApp();
  const [open, setOpen] = useState(false);
  const [polling, setPolling] = useState(false);
  const [, setTick] = useState(0);
  useEffect(() => onCalls(() => setTick((t) => t + 1)), []);
  // Polling is hidden unless asked for; a failed call is always shown, whoever made it.
  const calls = recentCalls().filter((c) => polling || !c.background || c.status === null || c.status >= 400).slice(0, 20);
  const jaeger = meta?.jaegerUrl;

  return (
    <aside data-testid="behind-the-scenes" className="fixed inset-x-0 bottom-0 z-40 border-t bg-card shadow-[0_-4px_16px_rgba(0,0,0,0.06)]">
      <button
        type="button"
        data-testid="behind-the-scenes-toggle"
        aria-expanded={open}
        onClick={() => setOpen((o) => !o)}
        className="flex w-full items-center justify-between px-4 py-2 text-sm font-medium hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring"
      >
        <span>
          Behind the scenes
          <span className="ml-2 text-xs font-normal text-muted-foreground">
            {calls[0] ? `last: ${calls[0].method} ${calls[0].path} → ${calls[0].status ?? "no answer"}` : "no calls yet"}
          </span>
        </span>
        {open ? <ChevronDown className="size-4" /> : <ChevronUp className="size-4" />}
      </button>
      {open && (
        <div className="grid max-h-[40vh] gap-4 overflow-auto border-t px-4 py-3 md:grid-cols-[2fr_1fr]">
          <div>
            <div className="mb-2 flex items-center justify-between">
              <h3 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Requests</h3>
              <label className="flex items-center gap-1.5 text-xs text-muted-foreground">
                <input type="checkbox" checked={polling} onChange={(e) => setPolling(e.target.checked)} /> include polling
              </label>
            </div>
            <table className="w-full text-xs" data-testid="request-log">
              <thead className="text-left text-muted-foreground">
                <tr>
                  <th className="py-1 pr-2 font-normal">method</th>
                  <th className="py-1 pr-2 font-normal">path</th>
                  <th className="py-1 pr-2 font-normal">status</th>
                  <th className="py-1 pr-2 font-normal">ms</th>
                  <th className="py-1 font-normal">trace</th>
                </tr>
              </thead>
              <tbody>
                {calls.map((c) => (
                  <tr key={c.id} className="border-t" data-testid="request-log-row">
                    <td className="py-1 pr-2 font-mono">{c.method}</td>
                    <td className="max-w-[28rem] truncate py-1 pr-2 font-mono" title={c.path}>{c.path}</td>
                    <td className={`py-1 pr-2 font-mono ${c.status && c.status < 400 ? "text-ok" : "text-error"}`}>{c.status ?? "–"}</td>
                    <td className="py-1 pr-2 font-mono">{c.durationMs}</td>
                    <td className="py-1 font-mono">
                      {c.traceId && jaeger ? (
                        <a data-testid="trace-link" className="inline-flex items-center gap-1 text-primary hover:underline" href={`${jaeger}/trace/${c.traceId}`} target="_blank" rel="noreferrer">
                          {c.traceId.slice(0, 12)}… <ExternalLink className="size-3" />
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
          <div>
            <h3 className="mb-2 text-xs font-semibold uppercase tracking-wide text-muted-foreground">What the backend says</h3>
            {facts.length === 0 ? (
              <p className="text-xs text-muted-foreground">Select something to see what happened behind it.</p>
            ) : (
              <ul className="space-y-1.5 text-sm" data-testid="facts">
                {facts.map((f) => (
                  <li key={f.key} data-testid={`fact-${f.key}`} className="rounded-md bg-muted px-2 py-1">{f.text}</li>
                ))}
              </ul>
            )}
          </div>
        </div>
      )}
    </aside>
  );
}
