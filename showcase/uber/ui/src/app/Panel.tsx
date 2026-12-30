import { useLayoutEffect, useRef, useState, useSyncExternalStore } from "react";
import { ChevronDown, ChevronUp, ExternalLink } from "lucide-react";
import { cn } from "@/lib/utils";
import { said } from "../logic/format";
import { onCalls, recentCalls } from "./api";
import { focusRing, textLink } from "./components";
import { isWeb, useApp } from "./context";

/** What the backend just did: the last 20 calls with their traces, and the facts of what is on the screen. */
export function BehindTheScenes() {
  const [open, setOpen] = useState(false);
  return (
    <aside aria-label="Behind the scenes" data-testid="behind-the-scenes" className="fixed inset-x-0 bottom-0 z-40">
      {open && <Drawer />}
      <button type="button" data-testid="behind-the-scenes-toggle" aria-expanded={open} onClick={() => setOpen(!open)}
        className={cn(focusRing, "flex h-(--bar) w-full cursor-pointer items-center justify-center gap-2 border-t border-border bg-card px-4 text-sm font-medium focus-visible:-outline-offset-3 sm:justify-start sm:px-6")}>
        {open ? <ChevronDown className="size-4" aria-hidden /> : <ChevronUp className="size-4" aria-hidden />} Behind the scenes
      </button>
    </aside>
  );
}

function Drawer() {
  const { meta, facts } = useApp();
  const [all, setAll] = useState(false);
  const calls = useSyncExternalStore(onCalls, recentCalls).filter((c) => all || !c.background || c.status === null || c.status >= 400).slice(0, 20);
  // It takes its room from the screen instead of lying on it.
  const drawer = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const page = document.documentElement.style;
    const watcher = new ResizeObserver(() => page.setProperty("--drawer", `${drawer.current!.offsetHeight}px`));
    watcher.observe(drawer.current!);
    return () => {
      watcher.disconnect();
      page.removeProperty("--drawer");
    };
  }, []);
  return (
    <div ref={drawer} tabIndex={0} role="group" aria-label="What happened" className={cn(focusRing, "grid max-h-[55dvh] gap-x-12 gap-y-6 overflow-auto border-t-2 border-foreground bg-card px-4 py-4 focus-visible:-outline-offset-3 md:grid-cols-[1fr_1.6fr] md:px-6")}>
      <div className="min-w-0 space-y-2">
        <h2 className="font-semibold">What the backend did</h2>
        {facts.length === 0 ? <p className="text-sm text-muted-foreground">Nothing to tell about this screen yet.</p> : (
          <ul data-testid="facts" className="space-y-1.5 text-sm">
            {facts.map((f, i) => (
              <li key={f.key + i} data-testid={`fact-${f.key}`} className="[overflow-wrap:anywhere]">
                {f.href ? <a href={f.href} target="_blank" rel="noreferrer" className={cn(textLink, focusRing)}>{said(f)} <ExternalLink className="inline size-3" aria-hidden /></a> : said(f)}
              </li>
            ))}
          </ul>
        )}
        {isWeb(meta?.lessonUrl) && <p className="text-sm"><a href={meta.lessonUrl} target="_blank" rel="noreferrer" className={cn(textLink, focusRing)}>The lesson behind this app <ExternalLink className="inline size-3" aria-hidden /></a></p>}
      </div>
      <div className="min-w-0 space-y-2">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="font-semibold">The last calls</h2>
          <label className="flex min-h-6 cursor-pointer items-center gap-2 text-sm text-muted-foreground"><input type="checkbox" data-testid="all-calls" checked={all} onChange={(e) => setAll(e.target.checked)} className="size-4 accent-foreground" /> with those the page repeats by itself</label>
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
                  <td className="py-1 font-mono">{c.traceId && isWeb(meta?.jaegerUrl) ? <a href={`${meta.jaegerUrl}/trace/${c.traceId}`} data-testid="trace-link" target="_blank" rel="noreferrer" aria-label={`Trace ${c.traceId.slice(0, 6)}`} className={cn(textLink, focusRing, "inline-flex items-center gap-1")}>{c.traceId.slice(0, 6)} <ExternalLink className="size-3" aria-hidden /></a> : "–"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
