import { useState } from "react";
import { cn } from "@/lib/utils";
import { Choice, focusRing, Mark, Name, Notice, paintOf, Quiet } from "../app/components";
import { useApp, useFacts, useNames, useTitle } from "../app/context";
import { keep, kept } from "../app/keep";
import { useLive } from "../app/live";
import type { Athlete, Board, BoardEntry, Friend, Items, Window } from "../app/types";
import { ApiError } from "../logic/apiError";
import { country, kilometres, noun } from "../logic/format";
import type { ActivityType } from "../recorder/types";

const WINDOWS: { value: Window; text: string }[] = [{ value: "day", text: "Today" }, { value: "week", text: "7 days" }, { value: "month", text: "30 days" }, { value: "all-time", text: "All time" }];
const outage = (error: unknown) => error instanceof ApiError && error.status === 503;

export function Boards() {
  const { me } = useApp();
  useTitle("Boards");
  const [type, setType] = useState<ActivityType>(() => kept<ActivityType>("board-type") ?? "RUN");
  const [region, setRegion] = useState("world");
  const [window, setWindow] = useState<Window>("week");
  const mine = useLive<Items<Athlete>>(`/api/athletes?ids=${me}`, (a) => (a ? null : 10_000));
  const friends = useLive<Items<Friend>>("/api/friends", (f) => (f ? null : 10_000));
  const countries = [...new Set([...(mine.data?.items ?? []), ...(friends.data?.items ?? []).filter((f) => f.status === "friends").map((f) => f.athlete)].map((a) => a.country))];
  const board = useLive<Board>(`/api/leaderboards/${type}?region=${region}&window=${window}&limit=20`, (_, error) => (outage(error) ? 2000 : 5000)); // an outage is told within 10 s (J5.2)
  // Never an old or a partial board: while it can't be read, it isn't shown.
  const there = board.error === null ? board.data : null;
  const state = there ? "there" : board.error === null ? "asking" : board.error instanceof ApiError && board.error.code === "being-rebuilt" ? "being-rebuilt" : "unavailable";
  useFacts(there?.facts ?? []);
  const nameOf = useNames(there ? [...there.entries, ...(there.me ? [there.me] : [])].map((e) => e.athleteId) : []);
  const most = there?.entries[0]?.metres ?? 0;
  return (
    <div className="max-w-2xl space-y-5">
      <h1 className="text-3xl font-bold tracking-tight sm:text-4xl">Who went furthest</h1>
      <div className="flex flex-wrap items-center gap-x-6 gap-y-2">
        <Choice label="Run or ride" name="board-type" value={type} onChange={(t) => (setType(t), keep("board-type", t))} options={[{ value: "RUN", text: "Runs", testId: "board-type-RUN" }, { value: "RIDE", text: "Rides", testId: "board-type-RIDE" }]} />
        <Choice label="Since when" name="board-window" value={window} onChange={setWindow} options={WINDOWS.map((w) => ({ ...w, testId: `window-${w.value}` }))} />
        <label className="flex items-center gap-2 text-sm">
          <span className="text-muted-foreground">Where</span>
          <select data-testid="region" value={region} onChange={(e) => setRegion(e.target.value)} className={cn(focusRing, "h-9 rounded-lg border-2 border-border bg-card px-2 font-medium")}>
            <option value="world">The world</option>
            {countries.map((c) => <option key={c} value={c}>{country(c)}</option>)}
          </select>
        </label>
      </div>
      <section data-testid="board" data-state={state} aria-live="off">
        {there ? (
          <>
            {there.me ? <p data-testid="my-place" data-rank={there.me.rank} data-metres={there.me.metres} className="mb-3 text-lg">You are number <strong className="tabular-nums">{there.me.rank}</strong>, with {kilometres(there.me.metres)} km.</p>
              : <p data-testid="my-place" className="mb-3 text-lg text-muted-foreground">You aren't on this board yet: no {noun(type)} of yours counts here.</p>}
            {there.entries.length === 0 ? <Quiet testId="board-empty">Nobody has been out for a {noun(type)} here in this time. The first one leads.</Quiet> : (
              <ol className="divide-y border-y">
                {there.entries.map((e) => <Entry key={e.athleteId} entry={e} name={nameOf(e.athleteId)} most={most} me={e.athleteId === me} />)}
                {there.me && !there.entries.some((e) => e.athleteId === me) && <>
                  <Gap after={there.entries.at(-1)!.rank} before={there.me.rank} />
                  <Entry entry={there.me} name={nameOf(me)} most={most} me />
                </>}
              </ol>
            )}
          </>
        ) : state === "asking" ? <Quiet>Looking at the board.</Quiet> : (
          <Notice tone={state === "being-rebuilt" ? "info" : "warn"} testId="board-says">{board.error instanceof ApiError && board.error.status === 503 && board.error.detail ? board.error.detail : "The leaderboards aren't available right now."}</Notice>
        )}
      </section>
    </div>
  );
}

/** Places that aren't shown, between the last one shown and the caller's. */
function Gap({ after, before }: { after: number; before: number }) {
  if (before - after < 2) return null;
  const text = before - after === 2 ? `Place ${after + 1} is left out` : `Places ${after + 1} to ${before - 1} are left out`;
  return <li data-testid="board-gap" className="list-none py-2 text-center text-sm text-muted-foreground"><span aria-hidden>⋮ </span>{text}</li>;
}

/** As long as it is far. */
const Entry = ({ entry: e, name, most, me }: { entry: BoardEntry; name: string; most: number; me: boolean }) => (
  <li value={e.rank} data-testid={`board-${e.athleteId}`} data-rank={e.rank} data-metres={e.metres} className="grid grid-cols-[2rem_2.5rem_1fr_auto] items-center gap-x-2 py-3">
    <span className="text-xl font-bold tabular-nums">{e.rank}</span>
    <Mark athleteId={e.athleteId} />
    <span className="min-w-0 truncate"><Name athlete={{ athleteId: e.athleteId, name }} className="font-semibold" />{me && <span className="text-muted-foreground"> (you)</span>}</span>
    <span className="text-lg font-semibold whitespace-nowrap tabular-nums">{kilometres(e.metres)}<span className="ml-1 text-sm font-normal text-muted-foreground">km</span></span>
    <span aria-hidden className="col-span-3 col-start-2 mt-1.5 h-1.5 min-w-1.5 rounded-full" style={{ width: `${most ? (100 * e.metres) / most : 0}%`, background: paintOf(e.athleteId) }} />
  </li>
);
