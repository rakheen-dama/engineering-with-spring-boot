import { useEffect, useState } from "react";
import { ChevronDown, ChevronUp } from "lucide-react";
import { get, onCalls, recentCalls } from "./api";
import { useApp } from "./context";
import { usePolling } from "./hooks";
import type { CommandEntry } from "./types";

// "Behind the scenes": every command the dashboard ran (actions one row each; the probes of one state reading in one
// row), with exit codes and durations, and this page's own API calls. Then the PATH the commands get and the repo the
// dashboard resolved. Never output or environment values beyond PATH.

export function BehindTheScenes() {
  const { meta, metaError } = useApp();
  const [open, setOpen] = useState(false);
  const [probes, setProbes] = useState(false);
  const [entries, setEntries] = useState<CommandEntry[]>([]);
  const [, setTick] = useState(0);
  useEffect(() => onCalls(() => setTick((t) => t + 1)), []);
  usePolling(async () => {
    if (!open) return;
    try {
      setEntries(await get<CommandEntry[]>("/api/commands", true));
    } catch {
      /* the state banner reports it */
    }
  }, 2000, [open]);

  const shown = entries.filter((e) => probes || !["poll", "stats", "images", "check"].includes(e.kind)).slice(0, 30);
  const calls = recentCalls().filter((c) => !c.background || c.status === null || c.status >= 400).slice(0, 10);
  const last = entries.find((e) => e.kind === "action");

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
            {last ? `last action: ${last.runs[0]?.command ?? ""}` : "the commands the dashboard runs"}
          </span>
        </span>
        {open ? <ChevronDown className="size-4" /> : <ChevronUp className="size-4" />}
      </button>
      {open && (
        <div className="grid max-h-[45vh] gap-4 overflow-auto border-t px-4 py-3 md:grid-cols-[2fr_1fr]">
          <div>
            <div className="mb-2 flex items-center justify-between">
              <h3 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Commands run</h3>
              <label className="flex items-center gap-1.5 text-xs text-muted-foreground">
                <input type="checkbox" checked={probes} onChange={(e) => setProbes(e.target.checked)} data-testid="show-probes" /> include probes
              </label>
            </div>
            <table className="w-full text-xs" data-testid="commands-log">
              <tbody>
                {shown.map((e) => (
                  <tr key={e.id} className="border-t align-top" data-testid="command-row">
                    <td className="py-1 pr-2 whitespace-nowrap text-muted-foreground">{new Date(e.at).toLocaleTimeString()}</td>
                    <td className="py-1 pr-2 whitespace-nowrap">{e.kind}{e.actionId ? ` #${e.actionId}` : ""}</td>
                    <td className="py-1">
                      {e.runs.map((r, i) => (
                        <div key={i} className="flex gap-2 font-mono">
                          <span className="min-w-0 flex-1 break-all">{r.command}</span>
                          <span className={r.exitCode === 0 ? "text-ok" : "text-error"}>{r.timedOut ? "timed out" : `exit ${r.exitCode ?? "–"}`}</span>
                          <span className="w-16 text-right text-muted-foreground">{r.durationMs} ms</span>
                        </div>
                      ))}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <div className="space-y-3 text-xs">
            <div>
              <h3 className="mb-1 font-semibold uppercase tracking-wide text-muted-foreground">This page's requests</h3>
              <ul className="space-y-0.5 font-mono" data-testid="request-log">
                {calls.map((c) => (
                  <li key={c.id}>
                    {c.method} {c.path} → <span className={c.status && c.status < 400 ? "text-ok" : "text-error"}>{c.status ?? "no answer"}</span> {c.durationMs} ms
                  </li>
                ))}
              </ul>
            </div>
            {!meta && metaError != null && (
              <p className="text-error" data-testid="meta-error">Couldn't read where the dashboard runs: {metaError instanceof Error ? metaError.message : String(metaError)}</p>
            )}
            {meta && (
              <div className="space-y-1">
                <h3 className="font-semibold uppercase tracking-wide text-muted-foreground">Where</h3>
                <p>repo <code className="font-mono break-all" data-testid="meta-repo">{meta.repo}</code></p>
                <p>kube context <code className="font-mono">{meta.kubeContext}</code> (named on every command)</p>
                <p>PATH <code className="font-mono break-all" data-testid="meta-path">{meta.path}</code></p>
              </div>
            )}
          </div>
        </div>
      )}
    </aside>
  );
}
