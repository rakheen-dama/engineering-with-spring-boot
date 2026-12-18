import { useEffect, useRef, useState } from "react";
import { X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { get, post } from "@/app/api";
import { ErrorText, Mono, StatusBadge } from "@/app/components";
import { useApp } from "@/app/context";
import { actionTone, actionWord, duration } from "@/app/format";
import { useNow } from "@/app/hooks";
import type { Action, OutputLine } from "@/app/types";
import { describe } from "./Home";

/** An action: its argv, its output as it arrives (server-sent events), its end, and Cancel while it runs. */
export function ActionDrawer() {
  const { openAction, setOpenAction, refresh } = useApp();
  const [action, setAction] = useState<Action | null>(null);
  const [lines, setLines] = useState<OutputLine[]>([]);
  const [error, setError] = useState<unknown>(null);
  const [follow, setFollow] = useState(true);
  const [disconnected, setDisconnected] = useState(false);
  const [connection, setConnection] = useState(0);     // bumped by Reconnect: opens the stream again
  const box = useRef<HTMLPreElement>(null);
  const now = useNow();

  useEffect(() => {
    if (!openAction) return;
    let closed = false;
    let latest = 0;         // only the newest detail request may land: an older "running" can't overwrite the end
    setAction(null);
    setLines([]);
    setError(null);
    setDisconnected(false);
    const load = (withOutput: boolean) => {
      const n = ++latest;
      get<Action>(`/api/actions/${openAction}`)
        .then((a) => {
          if (closed || n !== latest) return;
          setAction(a);
          if (withOutput && a.output) setLines(a.output);
        })
        .catch((e) => !closed && n === latest && setError(e));
    };
    load(false);
    const source = new EventSource(`/api/actions/${openAction}/stream`);
    const seen = new Set<number>();
    source.addEventListener("line", (e) => {
      const line = JSON.parse((e as MessageEvent).data) as OutputLine;
      if (seen.has(line.n) && line.n !== 0) return;
      seen.add(line.n);
      setLines((l) => [...l, line]);
    });
    source.addEventListener("end", () => {
      source.close();
      load(false);
      refresh();
    });
    // The live stream broke (the dashboard restarted, the network, a slow viewer cut off): say so, and show the
    // action as the dashboard has it now, output included. Reconnect opens the stream again.
    source.onerror = () => {
      source.close();
      if (closed) return;
      setDisconnected(true);
      load(true);
    };
    return () => {
      closed = true;
      source.close();
    };
  }, [openAction, refresh, connection]);

  useEffect(() => {
    if (follow && box.current) box.current.scrollTop = box.current.scrollHeight;
  }, [lines, follow]);

  if (!openAction) return null;
  const running = action?.state === "running";
  return (
    <div className="fixed inset-y-0 right-0 z-50 flex w-full max-w-3xl flex-col border-l bg-card shadow-2xl" role="dialog" aria-label="action" data-testid="action-drawer" data-state={action?.state ?? "loading"} data-action-id={openAction}>
      <header className="flex items-center gap-2 border-b px-4 py-3">
        <h2 className="font-semibold">{action ? describe(action) : `Action #${openAction}`}</h2>
        {action && <StatusBadge tone={actionTone[action.state]} testId="action-state">{actionWord[action.state]}</StatusBadge>}
        <div className="ml-auto flex items-center gap-2">
          {running && (
            <Button size="sm" variant="destructive" data-testid="action-cancel" onClick={() => post(`/api/actions/${openAction}/cancel`).catch(setError)}>
              Cancel
            </Button>
          )}
          <Button size="icon-sm" variant="ghost" aria-label="close" data-testid="action-close" onClick={() => setOpenAction(null)}>
            <X />
          </Button>
        </div>
      </header>
      <div className="space-y-2 border-b px-4 py-3 text-sm">
        <div><span className="text-muted-foreground">command </span><Mono testId="action-command">{action?.command ?? "…"}</Mono></div>
        <div className="flex flex-wrap gap-x-4 text-xs text-muted-foreground">
          <span>in <code className="font-mono">{action?.cwd}</code></span>
          <span data-testid="action-duration">{action ? duration(action.state === "running" ? now - Date.parse(action.startedAt) : action.durationMs) : ""}</span>
          {action?.exitCode != null && <span data-testid="action-exit">exit {action.exitCode}</span>}
        </div>
        {action?.cleanup && (
          <div data-testid="action-cleanup" className="rounded-md border border-warn/40 bg-warn/10 px-2 py-1 text-xs">
            Cleanup ran after the failed start: {action.cleanup.commands.join(", then ")} (exit {action.cleanup.exitCode ?? "–"})
          </div>
        )}
        <ErrorText error={error} />
        {disconnected && (
          <div data-testid="action-disconnected" className="flex items-center gap-2 rounded-md border border-warn/40 bg-warn/10 px-2 py-1 text-xs">
            The live output stopped; this is the action as the dashboard last reported it.
            <Button size="sm" variant="outline" data-testid="action-reconnect" onClick={() => setConnection((c) => c + 1)}>
              Reconnect
            </Button>
          </div>
        )}
      </div>
      <div className="flex items-center justify-between px-4 pt-2 text-xs text-muted-foreground">
        <span>output ({lines.length} lines)</span>
        <label className="flex items-center gap-1"><input type="checkbox" checked={follow} onChange={(e) => setFollow(e.target.checked)} /> follow</label>
      </div>
      <pre ref={box} data-testid="action-output" className="m-4 mt-2 flex-1 overflow-auto rounded-md bg-muted/60 p-3 font-mono text-xs leading-relaxed whitespace-pre-wrap">
        {lines.map((l, i) => (
          <div key={`${l.n}-${i}`} className={l.text.startsWith("──") || l.text.startsWith("$ ") ? "font-semibold text-warn" : undefined}>{l.text}</div>
        ))}
      </pre>
    </div>
  );
}
