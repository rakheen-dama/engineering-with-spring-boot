import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Failure, Length, Link, Quiet, Ruler, Still, textLink, Words } from "../app/components";
import { useApp, useFacts, useTitle } from "../app/context";
import { useAction, useLive } from "../app/live";
import type { Bench, ClipCard, Page, Positions, Shelf as ShelfAnswer } from "../app/types";
import { clock } from "../logic/format";

const SHOWN_FIRST = 4;

export function Shelf() {
  const { person } = useApp();
  useTitle("Shelf");
  const shelf = useLive<ShelfAnswer>("/api/shelf", () => 10_000);
  const positions = useLive<Positions>("/api/positions", () => 3000);
  useFacts(positions.data?.facts ?? []);
  const benches = shelf.data?.benches;

  return (
    <div data-testid="shelf" className="space-y-12">
      <h1 className="sr-only">Shelf</h1>
      <Failure error={shelf.error} testId="shelf-error" before={shelf.data ? "This is the shelf as it was." : undefined} />
      <LeftOff positions={positions.data} />
      {benches?.map((b) => <BenchRow key={b.bench.id} bench={b.bench} first={b.clips} nextCursor={b.nextCursor} />)}
      {benches?.length === 0 && (
        <div data-testid="shelf-empty" className="mx-auto max-w-prose space-y-3 py-12">
          <p className="text-xl font-semibold">Nothing is on the shelf yet.</p>
          <p>A clip appears here by itself as soon as it is ready. If you have just started Benchreel with <code className="text-sm">./run.sh up</code>, its four sample clips are being made right now.</p>
          {person?.role === "maker" ? <p><Link to="/upload" className={textLink}>Upload a clip of your own</Link></p> : <p>Makers can add clips: switch to Mara or Tomas at the top.</p>}
        </div>
      )}
      {!shelf.data && !shelf.error && <Quiet>Looking along the shelf…</Quiet>}
    </div>
  );
}

function LeftOff({ positions }: { positions: Positions | null }) {
  const [all, setAll] = useState(false);
  const items = positions?.items ?? [];
  if (items.length === 0) return null;
  const more = items.length - SHOWN_FIRST;
  return (
    <section aria-labelledby="left-off" className="space-y-4">
      <h2 id="left-off" className="text-xl font-semibold tracking-tight">Pick up where you left off</h2>
      <ul className="grid gap-3 md:grid-cols-2">
        {(all ? items : items.slice(0, SHOWN_FIRST)).map(({ clip, position }) => (
          <li key={clip.id}>
            <Link to={`/clips/${clip.id}`} data-testid={`pick-up-${clip.id}`} className="group flex h-full gap-4 rounded-md border bg-card p-3 hover:border-primary">
              <Still url={clip.stillUrl} className="aspect-video w-28 shrink-0 self-start" />
              <span className="flex min-w-0 flex-1 flex-col">
                <span className="text-sm font-medium text-primary tabular-nums">Pick up at {clock(position)}</span>
                <Words className="line-clamp-2 font-medium">{clip.title}</Words>
                <span className="mt-auto flex items-center gap-3 pt-2"><Ruler seconds={clip.lengthSeconds} at={position} className="flex-1" /><Length seconds={clip.lengthSeconds} /></span>
              </span>
            </Link>
          </li>
        ))}
      </ul>
      {more > 0 && <Button variant="outline" size="sm" onClick={() => setAll(!all)}>{all ? "Show fewer" : `Show ${more} more`}</Button>}
    </section>
  );
}

const newestFirst = (a: ClipCard, b: ClipCard) => b.readyAt.localeCompare(a.readyAt) || b.id.localeCompare(a.id);

/** A bench's clips. The shelf is read again and again and brings its newest; older pages stay as they were read: clips never change. */
function BenchRow({ bench, first, nextCursor }: { bench: Bench; first: ClipCard[]; nextCursor: string | null }) {
  const { client } = useApp();
  const [seen, setSeen] = useState(() => new Map(first.map((c) => [c.id, c])));
  const [cursor, setCursor] = useState<string | null | undefined>(undefined); // undefined: no page asked for yet
  const { busy, error, run } = useAction();
  if (first.some((c) => !seen.has(c.id))) setSeen(new Map([...seen, ...first.map((c) => [c.id, c] as const)]));
  const next = cursor === undefined ? nextCursor : cursor;
  const more = () => run(async () => {
    const page = await client.get<Page<ClipCard>>(`/api/benches/${bench.id}/clips?cursor=${encodeURIComponent(next!)}`);
    setSeen((all) => new Map([...all, ...page.items.map((c) => [c.id, c] as const)]));
    setCursor(page.nextCursor);
  });
  return (
    <section aria-labelledby={`bench-${bench.id}`} className="gap-x-8 lg:grid lg:grid-cols-[13rem_1fr]">
      <h2 id={`bench-${bench.id}`} className="pb-3 text-2xl leading-tight font-semibold tracking-tight text-balance lg:sticky lg:top-4 lg:self-start lg:pt-4">{bench.name}</h2>
      <div className="min-w-0 border-b-4 border-foreground/80">
        <ul className="divide-y">
          {[...seen.values()].sort(newestFirst).map((clip) => <li key={clip.id}><ClipRow clip={clip} /></li>)}
        </ul>
        <Failure error={error} />
        {next && <p className="py-3"><Button variant="outline" size="sm" disabled={busy} onClick={() => void more()}>{busy ? "Getting more…" : "Show older clips"}</Button></p>}
      </div>
    </section>
  );
}

function ClipRow({ clip }: { clip: ClipCard }) {
  return (
    <Link to={`/clips/${clip.id}`} data-testid={`clip-${clip.id}`} className="group grid grid-cols-[7.5rem_1fr] gap-4 py-4 sm:grid-cols-[14rem_1fr] sm:gap-6">
      <Still url={clip.stillUrl} className="aspect-video w-full" />
      <span className="flex min-w-0 flex-col">
        <Words className="text-lg leading-snug font-semibold group-hover:text-primary">{clip.title}</Words>
        {clip.summary && <Words className="mt-1 line-clamp-2 text-muted-foreground">{clip.summary}</Words>}
        <span className="mt-auto flex max-w-md items-center gap-3 pt-3"><Ruler seconds={clip.lengthSeconds} className="flex-1" /><Length seconds={clip.lengthSeconds} /></span>
      </span>
    </Link>
  );
}
