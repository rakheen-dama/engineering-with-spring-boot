import { useEffect, useLayoutEffect, useRef } from "react";
import { X } from "lucide-react";
import { cn } from "@/lib/utils";
import { useWatch } from "../app/api";
import { byline, focusRing, Freshness, Link, nameOf, Notice, Quiet, Spine, Stamp, textLink } from "../app/components";
import { TITLE_ID } from "../logic/address";
import { count } from "../logic/freshness";
import { plainWeekday } from "../logic/times";
import type { Title } from "../logic/types";
import { TABS } from "../logic/windows";

/** One title: beside the board where there is room, over it on a phone. */
export function TitlePanel({ titleId, close }: { titleId: string; close: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  useLayoutEffect(() => {
    const el = dialog.current!;
    if (matchMedia("(max-width: 47.99rem)").matches) el.showModal();
    else el.show();
    return () => el.close(); // gives the focus back to the row
  }, []);
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && dialog.current?.close();
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);
  return (
    <dialog ref={dialog} data-testid="title-panel" data-title={titleId} aria-label="A title" aria-labelledby="title-name" onClose={() => !dialog.current?.open && close()}
      className="fixed inset-0 z-30 m-0 h-dvh max-h-none w-full max-w-none overflow-y-auto overscroll-contain bg-card text-foreground md:top-(--top) md:bottom-[calc(var(--bar)+var(--drawer))] md:left-auto md:h-auto md:w-[27rem] md:border-l">
      <div className="relative p-5 sm:p-6">
        <button type="button" data-testid="title-close" aria-label="Close" onClick={() => dialog.current?.close()} className={cn(focusRing, "absolute top-3.5 right-3.5 grid size-11 cursor-pointer place-items-center rounded hover:bg-muted")}><X className="size-5" aria-hidden /></button>
        {/* Built anew for the next title, so that nothing of one stands under the other's name. */}
        <About key={titleId} titleId={titleId} />
      </div>
    </dialog>
  );
}

function About({ titleId }: { titleId: string }) {
  const possible = TITLE_ID.test(titleId);
  // Its characters are all plain in a path, and the gateway refuses them encoded.
  const view = useWatch<Title>("title", possible ? `/v1/titles/${titleId}` : null);
  const { data, offline, stale } = view;
  if (!possible) return <div className="mt-10"><Notice tone="info" testId="title-impossible">No title can have this id.</Notice></div>;
  if (!data) return <div className="mt-10">{offline ? <Notice testId="title-failed">Can’t reach the figures of this title. The page keeps asking.</Notice> : <Quiet className="late">Asking for this title.</Quiet>}</div>;
  return (
    <div className="space-y-6">
      <div className="flex min-h-20 items-start gap-3.5 pr-10">
        <Spine titleId={data.titleId} title={data.title} className="!h-20 !w-9 shrink-0 !text-base" />
        <div className="min-w-0 [overflow-wrap:anywhere]">
          <h2 id="title-name" className="font-book text-2xl leading-tight font-semibold">{nameOf(data)}</h2>
          <p className="mt-1">{byline(data)}</p>
          {data.title !== null && <p className="mt-1 font-mono text-sm text-muted-foreground">{data.titleId}</p>}
        </div>
      </div>
      <div className={cn("space-y-6", stale && "dimmed")}>
        <section>
          <h3 className="font-semibold">On the board</h3>
          <ul className="mt-2 divide-y border-y">
            {data.windows.map((w) => <Standing key={w.window} testId={`title-window-${w.window}`} name={TABS[w.window]} rank={w.rank} loans={w.loans} />)}
          </ul>
        </section>
        <section>
          <h3 className="font-semibold">On the last seven days’ sheets</h3>
          {data.days.length === 0 ? <Quiet className="mt-2">There are no sheets yet.</Quiet> : (
            <ul className="mt-2 divide-y border-y">
              {data.days.map((d) => <Standing key={d.id} testId={`title-day-${d.id}`} name={<Link to={`/sheets/day/${d.id}`} className={textLink}>{plainWeekday(d.id)}</Link>} rank={d.rank} loans={d.loans} stamp={<Stamp status={d.status} />} />)}
            </ul>
          )}
        </section>
      </div>
      <Freshness testId="title-freshness" shown={offline ? "offline" : data.state} figures={data} waking={view.waking} className="text-sm" />
    </div>
  );
}

function Standing({ testId, name, rank, loans, stamp }: { testId: string; name: React.ReactNode; rank: number | null; loans: number | null; stamp?: React.ReactNode }) {
  return (
    <li data-testid={testId} data-rank={rank ?? ""} data-loans={loans ?? ""} className="flex min-h-11 flex-wrap items-center gap-x-3 py-1.5">
      <span className="min-w-0 flex-1">{name}</span>
      {stamp && <span className="text-sm">{stamp}</span>}
      <span className="text-right tabular-nums">
        {loans === null ? <span className="text-muted-foreground">not among the first 1,000</span> : <><span className="font-semibold">{count(loans, "loan")}</span>{rank !== null && <span className="ml-2 inline-block min-w-16 text-muted-foreground">place {rank}</span>}</>}
      </span>
    </li>
  );
}
