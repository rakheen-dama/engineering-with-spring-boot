import { useRef, useState } from "react";
import { cn } from "@/lib/utils";
import { Choice, Failure, focusRing, Link, Mark, Name, Notice, paintOf, Quiet, textLink } from "../app/components";
import { learn, useApp, useFacts, useNames, useTitle } from "../app/context";
import { useAction, useLive, useRepeat } from "../app/live";
import { Sheet } from "../app/Sheet";
import type { Activity, Feed, Out, OutNow } from "../app/types";
import { activityPath, followPath } from "../logic/address";
import { ApiError } from "../logic/apiError";
import { extended, refreshed, type Pages } from "../logic/feed";
import { clock, kilometres, noun, speed, when } from "../logic/format";
import { isolated, visibleName } from "../logic/names";

type Of = "friends" | "me";

export function FeedScreen() {
  useTitle("Feed");
  const [of, setOf] = useState<Of>("friends");
  return (
    <div className="max-w-3xl space-y-8">
      <h1 className="sr-only">Feed</h1>
      <OutNowList />
      <section className="space-y-2">
        <Choice label="Whose" name="of" value={of} onChange={setOf} options={[{ value: "friends", text: "Friends", testId: "feed-friends" }, { value: "me", text: "Mine", testId: "feed-mine" }]} />
        <List key={of} of={of} />
      </section>
    </div>
  );
}

function OutNowList() {
  const { data, error } = useLive<OutNow>("/api/live", () => 5000, true);
  const items = error ? [] : (data?.items ?? []);
  const nameOf = useNames(items.map((i) => i.athleteId));
  if (error) return <Notice tone="warn" testId="out-unavailable">Following isn't available right now.</Notice>;
  if (!items.length) return null;
  return (
    <section aria-labelledby="out-now">
      <h2 id="out-now" className="mb-2 text-2xl font-bold tracking-tight">Out now</h2>
      <ul className="grid gap-3 sm:grid-cols-2">
        {items.map((o) => (
          <li key={o.athleteId}>
            <Link to={followPath(o.athleteId)} data-testid={`out-${o.athleteId}`} className="flex items-center gap-3 rounded-2xl border-2 border-foreground bg-card px-4 py-3 hover:bg-muted">
              <Mark athleteId={o.athleteId} className="h-10 w-12" />
              <span className="min-w-0 flex-1"><Name athlete={{ athleteId: o.athleteId, name: nameOf(o.athleteId) }} className="block text-lg leading-tight font-semibold" /><span className="text-sm text-muted-foreground">{doing[o.state]}</span></span>
              <span className="text-xl font-semibold tabular-nums">{kilometres(o.distanceMeters)}<span className="ml-1 text-sm font-normal text-muted-foreground">km</span></span>
            </Link>
          </li>
        ))}
      </ul>
    </section>
  );
}
const doing: Record<Out["state"], string> = { RECORDING: "Follow live", PAUSED: "Taking a break", FINISHED: "Just finished" };

function List({ of }: { of: Of }) {
  const { client } = useApp();
  const [pages, setPages] = useState<Pages<Activity> | null>(null);
  const here = useRef(pages);
  const [facts, setFacts] = useState<Feed["facts"]>([]);
  const [error, setError] = useState<unknown>(null);
  const older = useAction();
  const set = (next: Pages<Activity>) => setPages((here.current = next));
  const read = async (cursor: string | null, again: boolean): Promise<Pages<Activity>> => {
    const feed = await client.get<Feed>(`/api/feed?of=${of}&limit=20${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ""}`, { background: again });
    learn(...feed.items.map((i) => i.athlete));
    setFacts(feed.facts);
    return { items: feed.items, next: feed.nextCursor };
  };
  useRepeat(async (again) => {
    try {
      const newest = await read(null, again);
      set(here.current ? refreshed(here.current, newest) : newest);
      setError(null);
    } catch (e) {
      if (!(e instanceof ApiError && e.dropped)) setError(e);
    }
  }, () => 10_000, "feed");
  useFacts(facts);
  const more = (cursor: string) => older.run(async () => {
    const page = await read(cursor, false);
    // The newest page may have made everything else old meanwhile.
    if (here.current?.next === cursor) set(extended(here.current, page));
  });
  return (
    <>
      {error !== null && <Notice tone="warn" testId="feed-unavailable">The feed can't be loaded right now.{pages && " This is what it was."}</Notice>}
      {!pages ? error === null && <Quiet>Looking for activities.</Quiet> : pages.items.length === 0 ? (
        <Quiet testId="feed-empty">{of === "me" ? <>Nothing yet. <Link to="/" className={textLink}>Record your first run or ride</Link></> : <>None of your friends has been out yet, or you have none here. <Link to="/friends" className={textLink}>Look for friends</Link></>}</Quiet>
      ) : (
        <ul className="divide-y border-y">{pages.items.map((a) => <Row key={a.athlete.athleteId + a.activityId} activity={a} mine={of === "me"} />)}</ul>
      )}
      {pages?.next && <button type="button" data-testid="feed-more" disabled={older.busy} onClick={() => void more(pages.next!)} className={cn(textLink, focusRing, "cursor-pointer py-3 disabled:opacity-60")}>Show older ones</button>}
      <Failure error={older.error} />
    </>
  );
}

function Row({ activity: a, mine }: { activity: Activity; mine: boolean }) {
  const pace = speed(a.type, a.distanceMeters, a.movingSeconds);
  const { athleteId } = a.athlete;
  return (
    <li>
      <Link to={activityPath(athleteId, a.activityId)} data-testid={`activity-${a.activityId}`} data-meters={a.distanceMeters} data-type={a.type} aria-label={`${isolated(visibleName(a.athlete))}, ${noun(a.type)} of ${kilometres(a.distanceMeters)} km, ${when(a.endedAt)}`}
        className="group flex items-center gap-4 py-4 hover:bg-card focus-visible:-outline-offset-3 sm:gap-6">
        <Sheet plain line={a.outline} version={a.activityId} paint={paintOf(athleteId)} label="" className="size-24 shrink-0 sm:size-28" />
        <div className="min-w-0 flex-1">
          <p className="flex min-w-0 items-center gap-2 text-sm text-muted-foreground">{!mine && <Mark athleteId={athleteId} className="h-6 w-7" />}<span className="min-w-0">{!mine && <><Name athlete={a.athlete} className="font-semibold text-foreground" />, </>}{when(a.endedAt)}</span></p>
          <p className="mt-1 text-3xl leading-none font-bold tracking-tight whitespace-nowrap tabular-nums sm:text-4xl">{kilometres(a.distanceMeters)}<span className="ml-1 text-base font-normal tracking-normal text-muted-foreground">km {noun(a.type)}</span></p>
          <p className="mt-2 flex flex-wrap gap-x-5 text-sm tabular-nums"><span>{clock(a.movingSeconds)} moving</span>{pace && <span>{pace.value} {pace.unit}</span>}</p>
        </div>
      </Link>
    </li>
  );
}
