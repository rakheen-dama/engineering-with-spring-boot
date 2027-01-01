import { useLayoutEffect, useRef, useState } from "react";
import { ChevronDown, ChevronUp } from "lucide-react";
import { cn } from "@/lib/utils";
import { useCalls, useShownFacts } from "./api";
import { focusRing, textLink } from "./components";
import { isWeb, useMeta } from "./meta";

/** What the backend just did: the last 20 calls with their traces, and the facts of what is on the screen. */
export function BehindTheScenes({ className }: { className?: string }) {
  const [open, setOpen] = useState(false);
  return (
    <aside aria-label="Behind the scenes" data-testid="behind-the-scenes" className={cn("fixed inset-x-0 bottom-0 z-40", className)}>
      {open && <Drawer />}
      <button type="button" data-testid="behind-the-scenes-toggle" aria-expanded={open} onClick={() => setOpen(!open)}
        className={cn(focusRing, "flex h-(--bar) w-full cursor-pointer items-center justify-center gap-2 border-t bg-card px-4 text-sm font-medium focus-visible:-outline-offset-3 sm:justify-start sm:px-8")}>
        {open ? <ChevronDown className="size-4" aria-hidden /> : <ChevronUp className="size-4" aria-hidden />} Behind the scenes
      </button>
    </aside>
  );
}

function Drawer() {
  const meta = useMeta();
  const facts = useShownFacts();
  const calls = useCalls();
  // It takes its room from the page's end instead of lying on it.
  const drawer = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const page = document.documentElement.style;
    const watcher = new ResizeObserver(() => page.setProperty("--drawer", `${drawer.current?.offsetHeight ?? 0}px`));
    watcher.observe(drawer.current!);
    return () => {
      watcher.disconnect();
      page.removeProperty("--drawer");
    };
  }, []);
  return (
    <div ref={drawer} tabIndex={0} role="group" aria-label="What happened" className={cn(focusRing, "grid max-h-[55dvh] gap-x-12 gap-y-6 overflow-auto border-t-2 border-ink bg-card px-4 py-4 focus-visible:-outline-offset-3 sm:px-8 md:grid-cols-[1fr_1.4fr]")}>
      <div className="min-w-0 space-y-2">
        <h2 className="font-semibold">What the backend did</h2>
        {facts.length === 0 ? <p className="text-sm text-muted-foreground">Nothing to tell about this screen.</p> : (
          <ul data-testid="facts" className="space-y-1.5 text-sm">
            {facts.map((f) => <li key={f.key} data-testid={`fact-${f.key}`} className="[overflow-wrap:anywhere]">{f.text}</li>)}
          </ul>
        )}
        <p className="flex flex-wrap gap-x-5 gap-y-1 pt-2 text-sm">
          {isWeb(meta?.lessonUrl) && <a href={meta.lessonUrl} target="_blank" rel="noreferrer" className={textLink}>The lesson behind this app</a>}
          {meta && <a href={meta.apiDocs} target="_blank" rel="noreferrer" className={textLink}>API documentation</a>}
        </p>
      </div>
      <div className="min-w-0 space-y-2">
        <h2 className="font-semibold">The last 20 calls</h2>
        <table data-testid="request-log" className="w-full table-fixed text-xs">
          <thead className="text-left text-muted-foreground"><tr><th className="w-12 py-1 font-normal">Method</th><th className="py-1 font-normal">Path</th><th className="w-12 py-1 font-normal">Status</th><th className="w-12 py-1 font-normal">ms</th><th className="w-18 py-1 font-normal">Trace</th></tr></thead>
          <tbody>
            {calls.map((c) => (
              <tr key={c.id} data-testid="request-log-row" className="border-t align-top">
                <td className="py-1.5 font-mono">{c.method}</td>
                <td className="py-1.5 pr-2 font-mono break-all">{c.path}</td>
                <td className={cn("py-1.5 font-mono", c.status && c.status < 400 ? "text-ok" : "text-error")}>{c.status ?? "none"}</td>
                <td className="py-1.5 tabular-nums">{c.durationMs}</td>
                <td className="py-1.5 font-mono">{c.traceId && isWeb(meta?.jaegerUrl) ? <a href={`${meta.jaegerUrl}/trace/${encodeURIComponent(c.traceId)}`} data-testid="trace-link" target="_blank" rel="noreferrer" aria-label={`Trace ${c.traceId.slice(0, 7)}`} className={textLink}>{c.traceId.slice(0, 7)}</a> : "–"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
