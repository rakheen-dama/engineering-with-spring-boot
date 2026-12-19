import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Failure, Link, Quiet, StatusBadge, Still, textLink, Words } from "../app/components";
import { useApp, useTitle } from "../app/context";
import { useAction, useLive } from "../app/live";
import { useStages } from "../app/uploading";
import type { Clip, Page } from "../app/types";
import { dayAndTime, megabytes } from "../logic/format";
import { onItsWay, statusWord } from "../logic/saying";

const newestFirst = (a: Clip, b: Clip) => b.createdAt.localeCompare(a.createdAt) || b.id.localeCompare(a.id);

export function Bench() {
  const { client, person, uploading } = useApp();
  useTitle("My bench");
  const list = useLive<Page<Clip>>("/api/bench/clips", (page) => (page === null ? 5000 : page.items.some((c) => onItsWay(c.status)) ? 2000 : null));
  useStages(uploading.job?.phase, list.reload);
  const [older, setOlder] = useState<{ items: Clip[]; cursor: string | null } | null>(null);
  const { busy, error, run } = useAction();
  const next = older ? older.cursor : (list.data?.nextCursor ?? null);
  const more = () => run(async () => {
    const page = await client.get<Page<Clip>>(`/api/bench/clips?cursor=${encodeURIComponent(next!)}`);
    setOlder((o) => ({ items: [...(o?.items ?? []), ...page.items], cursor: page.nextCursor }));
  });
  const first = list.data?.items ?? [];
  const newest = new Set(first.map((c) => c.id));
  const all = [...first, ...(older?.items ?? []).filter((c) => !newest.has(c.id))].sort(newestFirst);

  return (
    <div className="mx-auto max-w-4xl space-y-6">
      <header className="flex flex-wrap items-baseline justify-between gap-3">
        <h1 className="text-2xl font-semibold tracking-tight">{person?.bench?.name ?? "My bench"}</h1>
        <Link to="/upload" className={textLink}>Upload a clip</Link>
      </header>
      <Failure error={list.error} before={list.data ? "This is your bench as it was." : undefined} />
      {list.data && all.length === 0 && <Quiet testId="bench-empty">Your bench is empty. A clip is here from the moment its upload begins.</Quiet>}
      {!list.data && !list.error && <Quiet>Looking at your bench…</Quiet>}
      {all.length > 0 && (
        <ul className="divide-y border-y">
          {all.map((c) => (
            <li key={c.id}>
              <Link to={`/bench/${c.id}`} data-testid={`clip-${c.id}`} className="group grid grid-cols-[5rem_1fr] items-center gap-x-4 gap-y-1 py-3 sm:grid-cols-[7rem_1fr_auto]">
                <Still url={c.stillUrl} className="row-span-2 aspect-video w-full sm:row-span-1" />
                <span className="min-w-0">
                  <Words className="font-semibold group-hover:text-primary">{c.title}</Words>
                  <span className="block text-sm text-muted-foreground tabular-nums">{dayAndTime(c.createdAt)}{c.sizeBytes !== null && `, ${megabytes(c.sizeBytes)}`}</span>
                </span>
                <span><StatusBadge tone={statusWord(c).tone} status={c.status}>{statusWord(c).text}</StatusBadge></span>
              </Link>
            </li>
          ))}
        </ul>
      )}
      <Failure error={error} />
      {next && <Button variant="outline" size="sm" disabled={busy} onClick={() => void more()}>{busy ? "Getting more…" : "Show older clips"}</Button>}
    </div>
  );
}
