import { useEffect, useState } from "react";
import { ChevronDown, ChevronUp, ExternalLink } from "lucide-react";
import { cn } from "@/lib/utils";
import { onCalls, recentCalls } from "./api";
import { textLink } from "./components";
import { useApp } from "./context";

/** "Behind the scenes": what the backend just did. The last 20 calls with their traces, and the facts of what is on the screen. */
export function BehindTheScenes() {
  const { meta, facts, run } = useApp();
  const [open, setOpen] = useState(false);
  const [all, setAll] = useState(false);
  const [, redraw] = useState(0);
  useEffect(() => onCalls(() => redraw((n) => n + 1)), []);
  // What the page asks again and again is left out, unless it failed or is wanted.
  const calls = recentCalls().filter((c) => all || !c.background || c.status === null || c.status >= 400).slice(0, 20);

  return (
    <aside aria-label="Behind the scenes" data-testid="behind-the-scenes" className="fixed inset-x-0 bottom-0 z-40 border-t bg-card">
      <button type="button" data-testid="behind-the-scenes-toggle" aria-expanded={open} onClick={() => setOpen(!open)}
        className="flex w-full cursor-pointer items-center justify-between gap-4 px-4 py-2 text-sm hover:bg-muted focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring">
        <span className="min-w-0 truncate"><span className="font-medium">Behind the scenes</span> {facts[0] && <span className="ml-2 text-muted-foreground">{facts.at(-1)!.text}</span>}</span>
        {open ? <ChevronDown className="size-4 shrink-0" aria-hidden /> : <ChevronUp className="size-4 shrink-0" aria-hidden />}
      </button>
      {open && (
        <div tabIndex={0} role="group" aria-label="What happened" className="grid max-h-[45vh] gap-x-8 gap-y-5 overflow-auto border-t px-4 py-4 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring md:grid-cols-[1fr_1.4fr]">
          <div className="min-w-0 space-y-2">
            <h2 className="text-sm font-semibold">What the backend says</h2>
            {facts.length === 0 ? <p className="text-sm text-muted-foreground">Nothing about this screen yet.</p> : (
              <ul data-testid="facts" className="space-y-1.5 text-sm">{facts.map((f, i) => <li key={f.key + i} data-testid={`fact-${f.key}`} className="border-l-2 border-primary pl-2 [overflow-wrap:anywhere]">{f.text}</li>)}</ul>
            )}
            {run && meta && <p className="text-sm"><Outside href={`${meta.temporalUrl}/${run}`} testId="run-link">This clip's run in Temporal</Outside></p>}
          </div>
          <div className="min-w-0 space-y-2">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h2 className="text-sm font-semibold">The last {calls.length === 20 ? 20 : ""} calls</h2>
              <label className="flex items-center gap-1.5 text-sm text-muted-foreground"><input type="checkbox" data-testid="all-calls" checked={all} onChange={(e) => setAll(e.target.checked)} /> with those the page repeats by itself</label>
            </div>
            <table data-testid="request-log" className="w-full table-fixed text-xs">
              <thead className="text-left text-muted-foreground"><tr><th className="w-14 py-1 font-normal">method</th><th className="py-1 font-normal">path</th><th className="w-12 py-1 font-normal">status</th><th className="w-12 py-1 font-normal">ms</th><th className="w-24 py-1 font-normal">trace</th></tr></thead>
              <tbody>
                {calls.map((c) => (
                  <tr key={c.id} data-testid="request-log-row" className="border-t align-top">
                    <td className="py-1 font-mono">{c.method}</td>
                    <td className="py-1 pr-2 font-mono break-all">{c.path}</td>
                    <td className={cn("py-1 font-mono", c.status && c.status < 400 ? "text-ok" : "text-error")}>{c.status ?? "none"}</td>
                    <td className="py-1 tabular-nums">{c.durationMs}</td>
                    <td className="py-1 font-mono">{c.traceId && meta ? <Outside href={`${meta.jaegerUrl}/trace/${c.traceId}`} testId="trace-link">{c.traceId.slice(0, 8)}</Outside> : "–"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </aside>
  );
}

const Outside = ({ href, testId, children }: { href: string; testId: string; children: React.ReactNode }) => (
  <a href={href} data-testid={testId} target="_blank" rel="noreferrer" className={cn(textLink, "inline-flex items-center gap-1")}>{children} <ExternalLink className="size-3" aria-hidden /></a>
);
