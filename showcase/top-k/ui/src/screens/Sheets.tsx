import { useState } from "react";
import { Download } from "lucide-react";
import { cn } from "@/lib/utils";
import { useFacts, useWatch } from "../app/api";
import { byline, Button, focusRing, Freshness, Link, nameOf, Notice, Page, Quiet, Spine, Stamp, textLink } from "../app/components";
import { useTitle } from "../app/meta";
import { count, number } from "../logic/freshness";
import { plainDay, sheetName, shortSheetName } from "../logic/times";
import type { Kind, Sheet, SheetHead, Sheets } from "../logic/types";

const GROUPS: [Kind, string][] = [["day", "Days"], ["month", "Months"], ["hour", "Hours"]];
const FIRST = 100;
const ALL = 1000;
const sheetPath = (kind: Kind, id: string, limit: number) => `/v1/sheets/${kind}/${id}?limit=${limit}`;

/** What is over: closed hours, days and months. */
export function SheetsScreen({ open }: { open: { kind: Kind; id: string } | null }) {
  const view = useWatch<Sheets>("sheets", "/v1/sheets");
  const { data, offline, stale } = view;
  useFacts();
  useTitle("Sheets");
  return (
    <Page>
      <div className={cn(open && "max-lg:hidden")}>
        <h1 className="font-book text-2xl leading-tight font-semibold sm:text-3xl">Sheets</h1>
        <Quiet className="mt-1">A sheet lists what was lent in an hour, a day or a month that is over. Loans can still be handed in for 7 days after it; from then on it is final.</Quiet>
      </div>
      <div className={cn("mt-3 min-h-12 sm:min-h-6", open && "max-lg:hidden")}>
        {data || offline ? <Freshness shown={offline ? "offline" : data!.state} figures={data} waking={view.waking} /> : <p className="late text-muted-foreground">Asking for the sheets.</p>}
      </div>
      <div className="mt-5 grid gap-x-12 gap-y-8 lg:grid-cols-[minmax(20rem,1fr)_2.2fr]">
        <nav aria-label="Sheets" className={cn("min-w-0 space-y-6", open && "max-lg:hidden", stale && "dimmed")}>
          {data && data.sheets.length === 0 && <Quiet testId="no-sheets">No hour has closed yet since counting began. The first sheet comes with the next full hour.</Quiet>}
          {data && GROUPS.map(([kind, name]) => {
            const sheets = data.sheets.filter((s) => s.kind === kind);
            return sheets.length > 0 && (
              <section key={kind}>
                <h2 className="font-semibold">{name}</h2>
                <ul className="mt-1.5 divide-y border-y">
                  {sheets.map((s) => <Entry key={s.id} sheet={s} zone={data.zone} open={open?.kind === kind && open.id === s.id} />)}
                </ul>
              </section>
            );
          })}
        </nav>
        <div className="min-w-0">
          {open ? <OpenSheet kind={open.kind} id={open.id} /> : <Quiet className="max-lg:hidden lg:pt-8">Choose a sheet to see its titles.</Quiet>}
        </div>
      </div>
    </Page>
  );
}

const attributes = (s: SheetHead) => ({ "data-status": s.status, "data-loans": s.loans, "data-later": s.cameInLater });

function Entry({ sheet: s, zone, open }: { sheet: SheetHead; zone: string; open: boolean }) {
  return (
    <li>
      <Link to={`/sheets/${s.kind}/${s.id}`} data-testid={`sheet-${s.kind}-${s.id}`} {...attributes(s)} aria-current={open ? "page" : undefined}
        className={cn("grid min-h-12 grid-cols-[minmax(0,1fr)_auto_5rem] items-center gap-x-2 px-2 max-sm:text-[0.9375rem] sm:gap-x-3 py-1.5 hover:bg-muted focus-visible:-outline-offset-3", open && "bg-card shadow-[inset_4px_0_0_var(--accent)]")}>
        <span className={cn("min-w-0", open && "font-semibold")}>{shortSheetName(s.kind, zone, s.start, s.end)}</span>
        <span className="tabular-nums">{count(s.loans, "loan")}</span>
        <span><Stamp status={s.status} className="text-xs" /></span>
      </Link>
    </li>
  );
}

function OpenSheet({ kind, id }: { kind: Kind; id: string }) {
  const [limit, setLimit] = useState(FIRST);
  const view = useWatch<Sheet>("sheets", sheetPath(kind, id, limit));
  const { data, offline, stale, error } = view;
  const back = <Link to="/sheets" data-testid="sheets-back" className={cn(textLink, "inline-block py-1 lg:hidden")}>All sheets</Link>;
  if (error?.status === 404) return <div className="space-y-4">{back}<Notice tone="info" testId="sheet-gone">There is no such sheet. Kept are the last 24 hours, 8 days and 2 months that are over.</Notice></div>;
  if (!data) return <div className="space-y-4">{back}{offline ? <Notice testId="sheet-failed">Can’t reach this sheet. The page keeps asking.</Notice> : <Quiet className="late">Asking for this sheet.</Quiet>}</div>;
  const s = data;
  return (
    <article data-testid="sheet" data-kind={s.kind} data-id={s.id} {...attributes(s)} className="space-y-5">
      {back}
      <header className="border bg-card px-4 py-4 sm:px-6 sm:py-5">
        <div className={cn("flex flex-wrap items-start justify-between gap-x-6 gap-y-3", stale && "dimmed")}>
          <h2 className="min-w-0 font-book text-2xl leading-tight font-semibold sm:text-3xl">{sheetName(s.kind, s.zone, s.start, s.end)}</h2>
          <Stamp testId="sheet-status" status={s.status} openUntilDay={s.openUntilDay} className="text-lg" />
        </div>
        <p className={cn("mt-3 text-lg tabular-nums", stale && "dimmed")}><span className="font-semibold">{count(s.loans, "loan")}</span>, {s.cameInLater === 0 ? "none of them handed in later" : `${number(s.cameInLater)} of them handed in after this ${s.kind} was over`}</p>
        <p className={cn("mt-1 max-w-prose text-muted-foreground", stale && "dimmed")}>{EXPLAINED[s.status](s)}</p>
        <div className="mt-4 flex flex-wrap items-center gap-x-6 gap-y-3">
          <a data-testid="sheet-csv" href={`/v1/sheets/${s.kind}/${s.id}/csv`} download className={cn(focusRing, "inline-flex min-h-11 items-center gap-2 rounded-md border border-ink bg-ink px-4 font-medium text-on-ink hover:brightness-110")}><Download className="size-4" aria-hidden />Download as CSV</a>
          {/* While all is well, a sheet's own time is the list's, and that is beside it from 1024 px on. */}
          <Freshness testId="sheet-freshness" shown={offline ? "offline" : s.state} figures={s} waking={view.waking} className={cn("text-sm", !stale && "lg:hidden")} />
        </div>
      </header>
      <div className={cn(stale && "dimmed")}>
        {s.titles.length === 0 ? <Quiet testId="sheet-empty">No loan of this {s.kind} was counted.</Quiet> : <Titles sheet={s} />}
        {s.titles.length === FIRST && view.path !== sheetPath(kind, id, ALL) && <Button data-testid="sheet-all" className="mt-5" busy={limit === ALL} disabled={limit === ALL} onClick={() => setLimit(ALL)}>Show every listed title</Button>}
        {s.titles.length === ALL && <Quiet className="mt-4">A sheet lists its first 1,000 titles.</Quiet>}
      </div>
    </article>
  );
}

const EXPLAINED: Record<SheetHead["status"], (s: SheetHead) => string> = {
  open: (s) => `Loans of this ${s.kind} can still be handed in, until ${plainDay(s.openUntilDay)}. The figures may grow until then.`,
  final: (s) => `No loan of this ${s.kind} can be handed in any more. These figures don’t change.`,
  incomplete: () => "Some loans are missing from these figures. This sheet doesn’t become final by itself; the counting room says what was lost.",
};

const Titles = ({ sheet }: { sheet: Sheet }) => (
  <table className="w-full table-fixed">
    <thead className="text-left text-sm text-muted-foreground"><tr><th className="w-11 pb-1.5 text-right font-normal">Place</th><th className="w-14" /><th className="pb-1.5 font-normal">Title</th><th className="w-20 pb-1.5 text-right font-normal">Loans</th></tr></thead>
    <tbody>
      {sheet.titles.map((t) => (
          <tr key={t.titleId} data-testid={`sheet-row-${t.titleId}`} data-rank={t.rank} data-loans={t.loans} className="border-t">
            <td className="py-2 text-right text-muted-foreground tabular-nums">{t.rank}</td>
            <td className="py-2 pl-3"><Spine titleId={t.titleId} title={t.title} /></td>
            <td className="py-2 pr-3 [overflow-wrap:anywhere]"><span className="font-book font-semibold">{nameOf(t)}</span> <span className="text-sm text-muted-foreground max-sm:block sm:ml-1.5">{byline(t)}</span></td>
            <td className="py-2 text-right font-semibold tabular-nums">{number(t.loans)}</td>
          </tr>
      ))}
    </tbody>
  </table>
);
