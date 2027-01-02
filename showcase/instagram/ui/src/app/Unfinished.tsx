import { useCallback, useEffect, useRef, useSyncExternalStore } from "react";
import { TriangleAlert } from "lucide-react";
import { cn } from "@/lib/utils";
import { several } from "../logic/format";
import { standingStill, stopped } from "../logic/unfinished";
import { focusRing, Link } from "./components";
import { useApp } from "./context";
import { keptSending, onSending } from "./keep";
import { useAsked } from "./live";
import { sendingNow, whenLetGo } from "./tabs";
import type { Drafts } from "./types";

/** While there is an upload that this page doesn't send itself, and otherwise. */
const WATCHED_MS = 10_000;
const SELDOM_MS = 60_000;

/** How many uploads have stopped. `ask`: My drafts asks for the drafts itself. */
export function useStopped(ask: boolean): number {
  const { client, drafts: book, uploads } = useApp().session;
  const drafts = useSyncExternalStore(book.subscribe, book.all);
  const jobs = useSyncExternalStore(uploads.subscribe, uploads.snapshot);
  const awaited = useRef(new Set<string>());
  const { data: still, reload } = useAsked<ReadonlySet<string>>(async () => {
    const ticket = book.asking();
    const { items } = await client.get<Drafts>("/api/drafts", true);
    book.listed(items, ticket);
    // First what this browser has begun, then what its tabs are sending: a tab says the second before the first.
    const begun = new Set(items.map((d) => d.id).filter(keptSending));
    const sending = await sendingNow();
    sending?.forEach((id) => {
      if (jobs.has(id) || awaited.current.has(id)) return;
      awaited.current.add(id);
      whenLetGo(id, () => (awaited.current.delete(id), now()));
    });
    return standingStill(items, { begunHere: (id) => begun.has(id), sending, quietMs: (id) => performance.now() - book.since(id) });
  }, (_, error) => (error || book.all().some((d) => d.status === "uploading" && !jobs.has(d.id)) ? WATCHED_MS : SELDOM_MS), ask ? "stopped" : null);
  // A tab that is hidden asks when it is shown.
  const now = useCallback(() => void (document.hidden || reload()), [reload]);
  useEffect(() => onSending(now), [now]);
  return stopped(drafts, (id) => jobs.get(id)?.phase, still ?? new Set()).length;
}

export const UploadsStopped = ({ count }: { count: number }) => (
  <div role="status" data-testid="unfinished-uploads" data-count={count} className="pointer-events-auto">
    <Link to="/drafts" className={cn(focusRing, "flex min-h-11 items-center gap-3 rounded-md bg-card px-4 shadow-lg shadow-black/25 hover:bg-muted")}>
      <TriangleAlert className="size-5 shrink-0 text-warn" aria-hidden />
      <span className="min-w-0 flex-1">{count === 1 ? "An upload has stopped" : `${several(count, "upload")} have stopped`}</span>
      <span className="shrink-0 underline decoration-field underline-offset-4">My drafts</span>
    </Link>
  </div>
);
