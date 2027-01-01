import { useEffect, useState, type KeyboardEvent } from "react";
import { cn } from "@/lib/utils";
import { useFacts, useWatch } from "../app/api";
import { focusRing, Freshness, nameOf, Page, Quiet, textLink } from "../app/components";
import { useTitle } from "../app/meta";
import { go } from "../app/route";
import { boardAt } from "../logic/address";
import { count } from "../logic/freshness";
import { WINDOWS, type Board as Figures, type Window } from "../logic/types";
import type { View } from "../logic/watch";
import { HEADINGS, since, TABS } from "../logic/windows";
import { Rows } from "./Rows";
import { TitlePanel } from "./TitlePanel";

export const boardPath = (window: Window) => `/v1/board/${window}`;
const windowOf = (path: string | null) => WINDOWS.find((w) => boardPath(w) === path) ?? null;

export function BoardScreen({ window, title }: { window: Window; title: string | null }) {
  const view = useWatch<Figures>("board", boardPath(window));
  // The tab follows the figures: until the next window has answered, the one that is shown stays chosen.
  const shown = windowOf(view.path) ?? window;
  useTitle(HEADINGS[shown]);
  useFacts(view.data?.facts);
  return (
    <Page>
      <BoardHead view={view} shown={shown} />
      <div className="mt-2 border-b" role="tablist" aria-label="Which loans">
        <Tabs shown={shown} wanted={window} choose={(w) => go(boardAt({ window: w, title }))} />
      </div>
      <Lines view={view} shown={shown} className="mt-3" />
      <div id="board-panel" role="tabpanel" aria-labelledby={`tab-${shown}`} className="mt-2">
        <List view={view} shown={shown} title={title} />
      </div>
      {title !== null && <TitlePanel titleId={title} close={() => go(boardAt({ window }))} />}
    </Page>
  );
}

export function BoardHead({ view: { data }, shown, wall = false }: { view: View<Figures>; shown: Window; wall?: boolean }) {
  return (
    <div className={wall ? "min-w-0" : "min-h-16"}>
      <h1 className={cn("font-book leading-tight font-semibold text-balance", wall ? "text-[length:max(1.5rem,5.2vmin)]" : "text-2xl sm:text-3xl")}>{HEADINGS[shown]}</h1>
      <p className={cn("text-muted-foreground tabular-nums", wall ? "min-h-[1.5em] text-[length:max(0.875rem,2.6vmin)]" : "mt-1 min-h-6")}>
        {data && <span key={data.window}><span data-testid="since">{since(data.window, data.zone, data.start, data.serverTime)}</span>{`, ${count(data.loans, "loan")} in all`}</span>}
      </p>
    </div>
  );
}

/** Always in the same place, whatever there is to say. */
export function Lines({ view, shown, className }: { view: View<Figures>; shown: Window; className?: string }) {
  const { data, offline } = view;
  return (
    <div className={cn("flex min-h-12 flex-col gap-x-8 sm:min-h-6 lg:flex-row lg:flex-wrap lg:items-baseline", className)}>
      {data || offline ? <Freshness shown={offline ? "offline" : data!.state} figures={data} waking={view.waking} /> : <p className="late text-muted-foreground">Asking for the figures.</p>}
      {data?.incomplete && <p data-testid="incomplete" className="font-medium text-warn">Some loans are missing from these figures.</p>}
      {data && shown === "today" && <p data-testid="late-note" className="text-muted-foreground">Vans and desks without signal can hand in loans up to 7 days later.</p>}
    </div>
  );
}

const NOBODY: Record<Window, string> = { "last-60-minutes": "No loan of the last 60 minutes has been counted.", today: "No loan of this day has been counted yet.", "this-month": "No loan of this month has been counted yet.", ever: "No loan has been counted yet." };

export function List({ view: { data, offline, stale }, shown, title, wall = false }: { view: View<Figures> & { stale: boolean }; shown: Window; title: string | null; wall?: boolean }) {
  if (!data) return offline ? <Quiet testId="no-figures" className="py-8">This page hasn’t had the figures for “{TABS[shown]}” yet. It keeps asking, and shows them as soon as there is an answer.</Quiet> : null;
  return (
    <section data-testid="board" aria-label={HEADINGS[shown]} data-window={data.window} data-revision={data.revision} data-counted-up-to={data.countedUpTo} data-start={data.start ?? ""} data-loans={data.loans} className={wall ? "flex min-h-0 flex-1 flex-col" : undefined}>
      {!wall && <ReadOut data={data} stale={stale} />}
      {data.titles.length === 0 && <Quiet testId="nobody" className="py-8 text-lg">{NOBODY[data.window]}</Quiet>}
      <Rows key={data.window} titles={data.titles} window={data.window} open={title} wall={wall} dimmed={stale} />
    </section>
  );
}

/** For who listens: the board says nothing by itself, and its first five when asked. */
function ReadOut({ data, stale }: { data: Figures; stale: boolean }) {
  const [said, say] = useState("");
  return (
    <div className="relative">
      <button type="button" data-testid="read-out" className={cn(textLink, "sr-only focus:not-sr-only focus:absolute focus:z-10 focus:bg-card focus:px-3 focus:py-1")}
        onClick={() => say(`${stale ? "The last figures we have. " : ""}${HEADINGS[data.window]}: ${data.titles.slice(0, 5).map((t) => `${t.rank}, ${nameOf(t)}, ${count(t.loans, "loan")}`).join("; ") || "nothing"}.`)}>
        Read out the first five
      </button>
      <p role="status" className="sr-only">{said}</p>
    </div>
  );
}

export function Tabs({ shown, wanted, choose, wall = false }: { shown: Window; wanted: Window; choose: (w: Window) => void; wall?: boolean }) {
  const onKeyDown = (e: KeyboardEvent<HTMLElement>) => {
    const step = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
    if (!step) return;
    const next = WINDOWS[(WINDOWS.indexOf(wanted) + step + WINDOWS.length) % WINDOWS.length];
    choose(next);
    e.currentTarget.querySelector<HTMLElement>(`[data-testid="tab-${next}"]`)?.focus();
  };
  return (
    <div className={cn("flex", wall ? "gap-x-[max(0.75rem,2.4vmin)] text-[length:max(0.875rem,2.6vmin)]" : "-mb-px justify-between gap-1 text-[0.9375rem] sm:justify-start sm:gap-7 sm:text-base")} onKeyDown={onKeyDown}>
      {WINDOWS.map((w) => (
        <button key={w} type="button" role="tab" id={`tab-${w}`} data-testid={`tab-${w}`} aria-selected={shown === w} aria-controls="board-panel" aria-busy={(wanted === w && shown !== w) || undefined} tabIndex={wanted === w ? 0 : -1} onClick={() => choose(w)}
          className={cn(focusRing, "cursor-pointer border-b-3 whitespace-nowrap", wall ? "pb-[0.6vmin]" : "min-h-11 px-0.5 max-[22.5rem]:text-sm max-[22.5rem]:whitespace-normal", shown === w ? "border-ink font-semibold" : "border-transparent text-muted-foreground hover:text-foreground aria-busy:border-border")}>
          {/* As wide as when it is chosen, so that its neighbours stay where they are. */}
          <span className="grid text-left after:invisible after:h-0 after:overflow-hidden after:font-semibold after:content-[attr(data-name)]" data-name={TABS[w]}>{TABS[w]}</span>
        </button>
      ))}
    </div>
  );
}

const WALL_MS = 15_000;

/** The hall's big screen: no page around it, and the next window every 15 s. */
export function Wall({ window }: { window: Window }) {
  const view = useWatch<Figures>("board", boardPath(window), true);
  const shown = windowOf(view.path) ?? window;
  const [going, setGoing] = useState(true);
  const [awake, setAwake] = useState(false);
  useTitle(HEADINGS[shown]);
  useFacts(view.data?.facts);
  useEffect(() => {
    if (!going) return;
    const next = WINDOWS[(WINDOWS.indexOf(window) + 1) % WINDOWS.length];
    const timer = setTimeout(() => go(boardAt({ window: next, wall: true }), true), WALL_MS);
    return () => clearTimeout(timer);
  }, [window, going]);
  // The controls are there for whoever moves a pointer; the hall doesn't see them.
  useEffect(() => {
    let timer: ReturnType<typeof setTimeout>;
    const wake = () => {
      setAwake(true);
      clearTimeout(timer);
      timer = setTimeout(() => setAwake(false), 4000);
    };
    globalThis.addEventListener("pointermove", wake);
    globalThis.addEventListener("keydown", wake);
    return () => {
      clearTimeout(timer);
      globalThis.removeEventListener("pointermove", wake);
      globalThis.removeEventListener("keydown", wake);
    };
  }, []);
  return (
    <div data-testid="wall" data-awake={awake || undefined} className={cn("group flex h-dvh flex-col overflow-hidden px-[3vmin] pt-[2.4vmin] pb-[2vmin]", !awake && "cursor-none")}>
      <div className="flex flex-wrap items-start justify-between gap-x-[4vmin] gap-y-[1vmin]">
        <BoardHead view={view} shown={shown} wall />
        <div role="tablist" aria-label="Which loans"><Tabs wall shown={shown} wanted={window} choose={(w) => go(boardAt({ window: w, wall: true }), true)} /></div>
      </div>
      <Lines view={view} shown={shown} className="my-[1.6vmin] !min-h-[1.5em] text-[length:max(0.8125rem,2.4vmin)] leading-normal" />
      <div id="board-panel" role="tabpanel" aria-labelledby={`tab-${shown}`} className="flex min-h-0 flex-1 flex-col"><List view={view} shown={shown} title={null} wall /></div>
      <div className="fixed right-4 bottom-[calc(var(--bar)+1rem)] z-50 flex gap-5 bg-card px-4 py-3 opacity-0 shadow-lg focus-within:opacity-100 group-data-awake:opacity-100">
        <button type="button" data-testid="wall-pause" className={cn(textLink, "cursor-pointer")} onClick={() => setGoing(!going)}>{going ? "Stay on this window" : "Go on changing"}</button>
        <button type="button" data-testid="wall-leave" className={cn(textLink, "cursor-pointer")} onClick={() => go(boardAt({ window }))}>Leave the wall screen</button>
      </div>
    </div>
  );
}
