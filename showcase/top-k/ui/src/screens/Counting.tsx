import type { ReactNode } from "react";
import { cn } from "@/lib/utils";
import { useFacts, useWatch } from "../app/api";
import { Freshness, Page, Quiet } from "../app/components";
import { useTitle } from "../app/meta";
import { count, number } from "../logic/freshness";
import { moment } from "../logic/times";
import type { Counting as Figures, Gap, SetAside } from "../logic/types";

const ASIDE: Record<SetAside["reason"], string> = { unreadable: "couldn’t be read", "refused-by-database": "the database refused it" };
const LOST: Record<Gap["reason"], string> = { "records-expired": "counting was away for longer than the loans are kept", "log-shorter": "the end of the log was lost", "topic-recreated": "the log was made anew" };
const aSecond = new Intl.NumberFormat("en-GB", { maximumFractionDigits: 1 });

/** For the operator: does counting keep up, and was anything left out? */
export function Counting() {
  const view = useWatch<Figures>("counting", "/api/counting");
  const { data, offline, stale } = view;
  useFacts();
  useTitle("Counting room");
  return (
    <Page>
      <h1 className="font-book text-2xl leading-tight font-semibold sm:text-3xl">Counting room</h1>
      <Quiet className="mt-1">Does counting keep up with the desks, and was anything left out?</Quiet>
      <div className="mt-3 min-h-12 sm:min-h-6">
        {data || offline ? <Freshness shown={offline ? "offline" : data!.state} figures={data && { ...data, waiting: data.partitions.reduce((n, p) => n + p.waiting, 0) }} waking={view.waking} /> : <p className="late text-muted-foreground">Asking the counting room.</p>}
      </div>
      {data && <div className={cn("mt-5 space-y-10", stale && "dimmed")}><Partitions data={data} /><LeftOut data={data} /></div>}
    </Page>
  );
}

function Partitions({ data }: { data: Figures }) {
  return (
    <section>
      <h2 className="font-semibold">The four partitions of the loans, each counted on a shard of its own</h2>
      {data.state === "stopped" && <p className="mt-1 text-warn">Counting has stopped: these are the speeds and the waiting loans of its last report.</p>}
      <table className="mt-3 w-full max-w-4xl max-md:block">
        <thead className="text-sm text-muted-foreground max-md:sr-only"><tr>{["Partition", "Loans a second", "Row updates a second", "Waiting, about", "Counted up to"].map((h, i) => <th key={h} className={cn("pb-1.5 font-normal", i === 0 ? "text-left" : "text-right")}>{h}</th>)}</tr></thead>
        <tbody className="max-md:grid max-md:gap-3">
          {data.partitions.map((p) => (
            <tr key={p.partition} data-testid={`partition-${p.partition}`} data-waiting={p.waiting} data-counted-up-to={p.countedUpTo} className="border-t max-md:grid max-md:grid-cols-2 max-md:gap-x-4 max-md:border max-md:bg-card max-md:p-3">
              <th scope="row" className="py-3 text-left font-semibold max-md:col-span-2 max-md:py-1">{p.partition} <span className="font-normal text-muted-foreground">on shard {p.shard}</span></th>
              <Cell name="Loans a second">{aSecond.format(p.loansPerSecond)}</Cell>
              <Cell name="Row updates a second">{aSecond.format(p.rowsPerSecond)}</Cell>
              <Cell name="Waiting, about">{number(p.waiting)}</Cell>
              <Cell name="Counted up to">{moment(data.zone, p.countedUpTo, data.serverTime)}{p.held && <span data-testid={`held-${p.partition}`} className="block text-sm text-info">a transaction is still open</span>}</Cell>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}

const Cell = ({ name, children }: { name: string; children: ReactNode }) => <td className="py-3 pl-4 text-right tabular-nums max-md:p-0 max-md:py-1 max-md:text-left"><span aria-hidden className="block text-sm text-muted-foreground md:hidden">{name}</span>{children}</td>;

function LeftOut({ data: { repeats, setAside, gaps, zone, serverTime } }: { data: Figures }) {
  const at = (iso: string) => moment(zone, iso, serverTime);
  return (
    <div className="grid gap-x-12 gap-y-8 lg:grid-cols-3">
      <Part testId="repeats" n={repeats.requests} name="Repeats">
        <p>{repeats.requests === 0 ? "No request came a second time." : `${count(repeats.requests, "request")} ${repeats.requests === 1 ? "was a repeat" : "were repeats"} and not counted again, ${number(repeats.lastMinute)} of them in the last minute.`}</p>
      </Part>
      <Part testId="set-aside" n={setAside.count} name="Set aside">
        <p>{setAside.count === 0 ? "Every request could be counted." : `${count(setAside.count, "request")} couldn’t be counted and ${setAside.count === 1 ? "waits" : "wait"} for somebody to look.`}</p>
        <Latest>{setAside.latest.map((s) => (
          <li key={`${s.partition}-${s.firstOffset}`} className="py-2">{count(s.loans, "loan")} {s.deskId ? `from ${s.deskId}` : "from a desk nobody can name"}: {ASIDE[s.reason]}<span className="block text-sm text-muted-foreground">{at(s.at)}, partition {s.partition}, records {s.firstOffset} to {s.lastOffset}</span></li>
        ))}</Latest>
      </Part>
      <Part testId="gaps" n={gaps.count} name="Gaps">
        <p>{gaps.count === 0 ? "No loss was noticed." : `Loans were lost ${gaps.count === 1 ? "once" : `${number(gaps.count)} times`}. The windows and sheets they belong to are incomplete.`}</p>
        <Latest>{gaps.latest.map((g) => (
          <li key={`${g.partition}-${g.fromOffset}-${g.noticedAt}`} className="py-2">Loans made between {at(g.loanedFrom)} and {at(g.loanedTo)} may be missing: {LOST[g.reason]}<span className="block text-sm text-muted-foreground">noticed {at(g.noticedAt)}, partition {g.partition}, {g.toOffset === null ? `from record ${g.fromOffset} on` : `records ${g.fromOffset} to ${g.toOffset}`}</span></li>
        ))}</Latest>
      </Part>
    </div>
  );
}

const Part = ({ testId, n, name, children }: { testId: string; n: number; name: string; children: ReactNode }) => (
  <section data-testid={testId} data-count={n} className="min-w-0 border-t-2 border-foreground pt-3">
    <h2 className="flex items-baseline justify-between font-semibold"><span>{name}</span><span className="text-2xl tabular-nums">{number(n)}</span></h2>
    <div className="mt-1 [overflow-wrap:anywhere]">{children}</div>
  </section>
);
const Latest = ({ children }: { children: ReactNode[] }) => children.length > 0 && <ul className="mt-2 divide-y border-t">{children}</ul>;
