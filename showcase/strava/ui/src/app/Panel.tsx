import { useEffect, useState } from "react";
import { ChevronDown, ChevronUp, ExternalLink } from "lucide-react";
import { cn } from "@/lib/utils";
import { onCalls, recentCalls } from "./api";
import { focusRing, textLink } from "./components";
import { useApp } from "./context";
import { recorder, useTicking } from "./recording";

/** "Behind the scenes": what the backend just did. The last 20 calls with their traces, and the facts of what is on the screen. */
export function BehindTheScenes() {
  const [open, setOpen] = useState(false);
  return (
    <aside aria-label="Behind the scenes" data-testid="behind-the-scenes">
      {open && <Drawer />}
      <button type="button" data-testid="behind-the-scenes-toggle" aria-expanded={open} aria-label="Behind the scenes" onClick={() => setOpen(!open)}
        className={cn(focusRing, "fixed right-0 bottom-0 z-40 flex h-(--bar) w-1/5 cursor-pointer flex-col items-center justify-center gap-1 border-t bg-card text-xs text-muted-foreground hover:text-foreground focus-visible:-outline-offset-3 md:inset-x-0 md:w-full md:flex-row md:justify-start md:gap-2 md:px-6 md:text-sm")}>
        {open ? <ChevronDown className="size-5 md:size-4" aria-hidden /> : <ChevronUp className="size-5 md:size-4" aria-hidden />}
        <span className="md:hidden">Behind</span><span className="hidden md:inline">Behind the scenes</span>
      </button>
    </aside>
  );
}

function Drawer() {
  const { meta, facts } = useApp();
  const [all, setAll] = useState(false);
  const [, redraw] = useState(0);
  useEffect(() => onCalls(() => redraw((n) => n + 1)), []);
  useTicking(1000);
  // What the page asks again and again is left out, unless it failed or is wanted.
  const calls = recentCalls().filter((c) => all || !c.background || c.status === null || c.status >= 400).slice(0, 20);
  const said = [...recorded(), ...facts];
  return (
    <div tabIndex={0} role="group" aria-label="What happened" className={cn(focusRing, "fixed inset-x-0 bottom-(--bar) z-40 grid max-h-[55vh] gap-x-10 gap-y-5 overflow-auto border-t-2 border-foreground bg-card px-4 py-4 focus-visible:-outline-offset-3 md:grid-cols-[1fr_1.5fr] md:px-6")}>
      <div className="min-w-0 space-y-2">
        <h2 className="font-semibold">What this phone and the backend did</h2>
        {said.length === 0 ? <p className="text-sm text-muted-foreground">Nothing about this screen yet.</p> : <ul data-testid="facts" className="space-y-1.5 text-sm">{said.map((f, i) => <li key={f.key + i} data-testid={`fact-${f.key}`} className="[overflow-wrap:anywhere]">{f.text}</li>)}</ul>}
      </div>
      <div className="min-w-0 space-y-2">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="font-semibold">The last calls</h2>
          <label className="flex items-center gap-2 text-sm text-muted-foreground"><input type="checkbox" data-testid="all-calls" checked={all} onChange={(e) => setAll(e.target.checked)} className="size-4 accent-primary" /> with those the page repeats by itself</label>
        </div>
        {calls.length === 0 ? <p className="text-sm text-muted-foreground">None yet.</p> : (
          <table data-testid="request-log" className="w-full table-fixed text-xs">
            <thead className="text-left text-muted-foreground"><tr><th className="w-14 py-1 font-normal">Method</th><th className="py-1 font-normal">Path</th><th className="w-12 py-1 font-normal">Status</th><th className="w-12 py-1 font-normal">ms</th><th className="w-20 py-1 font-normal">Trace</th></tr></thead>
            <tbody>
              {calls.map((c) => (
                <tr key={c.id} data-testid="request-log-row" className="border-t align-top">
                  <td className="py-1 font-mono">{c.method}</td>
                  <td className="py-1 pr-2 font-mono break-all">{c.path}</td>
                  <td className={cn("py-1 font-mono", c.status && c.status < 400 ? "text-ok" : "text-error")}>{c.status ?? "none"}</td>
                  <td className="py-1 tabular-nums">{c.durationMs}</td>
                  <td className="py-1 font-mono">{c.traceId && meta && /^https?:/.test(meta.jaegerUrl) ? <a href={`${meta.jaegerUrl}/trace/${c.traceId}`} data-testid="trace-link" target="_blank" rel="noreferrer" className={cn(textLink, focusRing, "inline-flex items-center gap-1")}>{c.traceId.slice(0, 6)} <ExternalLink className="size-3" aria-hidden /></a> : "–"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}

/** What the recorder in this page has to say for itself. */
function recorded() {
  const { recording, writtenAt, liveCarried, saved } = recorder.snapshot;
  const points = (n: number) => `${n} point${n === 1 ? "" : "s"}`;
  const facts: { key: string; text: string }[] = [];
  if (recording) {
    facts.push({ key: "recorded", text: `recorded ${points(recording.points.at.length)}, no request to save them yet` });
    if (writtenAt !== null) facts.push({ key: "journal", text: `journal written ${Math.max(0, Math.round((performance.now() - writtenAt) / 1000))} s ago` });
    if (liveCarried !== null) facts.push({ key: "live-update", text: `the last live update carried ${points(liveCarried)}` });
  }
  if (saved) facts.push({ key: "recorded", text: `recorded ${points(saved.points)}, ${saved.requests} request${saved.requests === 1 ? "" : "s"}` }, ...saved.facts);
  return facts;
}
