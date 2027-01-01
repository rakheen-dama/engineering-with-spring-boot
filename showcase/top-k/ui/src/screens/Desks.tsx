import { useId, useRef, useState, type ReactNode } from "react";
import { cn } from "@/lib/utils";
import { send, useFacts, useWatch } from "../app/api";
import { Button, focusRing, Notice, Page, Quiet } from "../app/components";
import { useTitle } from "../app/meta";
import { count, number } from "../logic/freshness";
import { Failure } from "../logic/http";
import { LastWins } from "../logic/last";
import type { ComparedWindow, Comparison, Desks as Standing } from "../logic/types";
import { TABS } from "../logic/windows";

type Path = "lending" | "van" | "line" | "lost-answers" | "comparison";

/**
 * One thing that buttons change, with what is under way and what went wrong. Different things don't wait for each other.
 * Of two that change the same thing, the last press wins.
 */
function useThing(path: Path, take: (now: Standing) => void) {
  const [things] = useState(() => new LastWins());
  const [busy, setBusy] = useState<string | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const run = async (name: string, act: () => Promise<boolean>) => {
    setBusy(name);
    setProblem(null);
    try {
      if (await act()) setBusy(null);
    } catch (e) {
      setBusy(null);
      setProblem(wrong(name, e));
    }
  };
  return {
    busy, problem,
    /** As often as somebody likes, and again if the answer got lost. */
    set: (name: string, body: unknown) => () => run(name, () => things.press(() => send<Standing>("PUT", `/api/demo/${path}`, body), take)),
    /** Doing it twice would be something else: a lost answer isn't asked for again, and its button is off meanwhile. */
    once: (name: string, body?: unknown) => () => run(name, async () => {
      take(await send<Standing>("POST", `/api/demo/${path}`, body));
      return true;
    }),
  };
}
type Thing = ReturnType<typeof useThing>;

function wrong(name: string, e: unknown) {
  if (!(e instanceof Failure)) return "Something went wrong on this page.";
  if (e.code === "busy") return `“${name}” wasn’t done: too much at once. Press it again in a moment.`;
  return e.status === 0 || e.status >= 500 ? `No answer came to “${name}”. It may have been done all the same: look at how things stand before you press again.` : e.message;
}

/** The stand-in's buttons. It plays forty branches and a van, and keeps books of its own. */
export function Desks() {
  const view = useWatch<Standing>("desks", "/api/demo/desks");
  const { data, offline, stale } = view;
  const known = useRef(data);
  known.current = data;
  // Two things may be answered in another order than they were done.
  const take = (now: Standing) => {
    if (!known.current || now.serverTime >= known.current.serverTime) view.take(now);
  };
  useFacts();
  useTitle("The desks");

  return (
    <div>
      <div data-testid="not-dueslip" className="bg-foreground text-background"><p className="mx-auto max-w-[88rem] px-4 py-3 text-lg font-semibold sm:px-8">This is not Dueslip. It plays the libraries.</p></div>
      <Page>
        <h1 className="font-book text-2xl leading-tight font-semibold sm:text-3xl">The desks</h1>
        <Quiet className="mt-1">Forty branches and a van lend books and hand their loans in at Dueslip’s front door. They keep their own books, so that the two can be compared.</Quiet>
        <div className="mt-4 min-h-14 space-y-3">
          {offline ? <Notice testId="desks-offline">The desks aren’t answering.{data ? " Below is how things stood last." : " This page keeps asking."}</Notice> : data && <p data-testid="desks-now" className={cn("max-w-prose", stale && "dimmed")}>{now(data)}</p>}
        </div>
        {!data && !offline && <Quiet className="late mt-4">Asking the desks.</Quiet>}
        {data && (
          <div className={cn("mt-4 grid items-start gap-x-14 gap-y-10 lg:grid-cols-[1fr_1fr]", stale && "dimmed")}>
            <div className="divide-y border-y">
              <Lending data={data} take={take} />
              <Van data={data} take={take} />
              <Line data={data} take={take} />
              <Lose data={data} take={take} />
            </div>
            <div className="space-y-8">
              <Books data={data} />
              <Compare data={data} take={take} />
            </div>
          </div>
        )}
      </Page>
    </div>
  );
}

const now = (d: Standing) => (!d.ready ? "The desks are handing in the loans of the last days. That happens once." : d.lending.loansPerSecond === 0 ? "Nobody is lending." : `The desks are lending ${count(d.lending.loansPerSecond, "book")} a second.`);

interface Acts { data: Standing; take: (now: Standing) => void }

const Under = ({ thing: { busy, problem } }: { thing: Thing }) => (
  <>
    {busy && <p role="status" data-testid="desks-pending" className="late basis-full text-sm text-muted-foreground">“{busy}” is on its way to the desks.</p>}
    {problem && <div className="basis-full"><Notice testId="desks-problem">{problem}</Notice></div>}
  </>
);

const Part = ({ name, state, thing, children }: { name: string; state: ReactNode; thing: Thing; children: ReactNode }) => (
  <section className="space-y-3 py-5">
    <div><h2 className="font-semibold">{name}</h2><p className="text-muted-foreground tabular-nums">{state}</p></div>
    <div className="flex flex-wrap items-end gap-3">{children}<Under thing={thing} /></div>
  </section>
);

/** A whole number that somebody types, or null if it isn't one from `min` to `max`. */
function useNumber(first: number, min: number, max: number) {
  const [text, setText] = useState(String(first));
  const n = /^\d{1,6}$/.test(text.trim()) ? Number(text) : NaN;
  return { text, setText, value: n >= min && n <= max ? n : null, wrong: `${number(min)} to ${number(max)}` };
}
function NumberField({ label, testId, field }: { label: string; testId: string; field: ReturnType<typeof useNumber> }) {
  const id = useId();
  const wrong = field.value === null;
  return (
    <div>
      <label htmlFor={id} className="block text-sm">{label}, <span id={`${id}-range`} className={cn(wrong ? "font-medium text-error" : "text-muted-foreground")}>{field.wrong}</span></label>
      <input id={id} data-testid={testId} inputMode="numeric" autoComplete="off" value={field.text} onChange={(e) => field.setText(e.target.value)} aria-invalid={wrong || undefined} aria-describedby={`${id}-range`}
        className={cn(focusRing, "mt-1 block h-11 w-full rounded-md border border-input bg-card px-3 text-lg tabular-nums aria-invalid:border-error")} />
    </div>
  );
}

function Lending({ data, take }: Acts) {
  const thing = useThing("lending", take);
  const rate = useNumber(200, 0, 2000);
  return (
    <Part name="Lending" thing={thing} state={data.lending.loansPerSecond === 0 ? "Stopped. What is waiting is still handed in." : `${count(data.lending.loansPerSecond, "book")} a second, over all desks`}>
      <NumberField label="Books a second" testId="lend-rate" field={rate} />
      <Button strong data-testid="lend-start" disabled={rate.value === null} busy={thing.busy === "Start lending"} onClick={thing.set("Start lending", { loansPerSecond: rate.value })}>Start lending</Button>
      <Button data-testid="lend-stop" busy={thing.busy === "Stop lending"} onClick={thing.set("Stop lending", { loansPerSecond: 0 })}>Stop lending</Button>
    </Part>
  );
}

function Van({ data: { van }, take }: Acts) {
  const thing = useThing("van", take);
  return (
    <Part name="The van" thing={thing} state={van.outOfReach ? `Out of reach, with ${count(van.loansOnBoard, "loan")} on board` : "Has signal, and hands in like every desk"}>
      <Button data-testid="van-away" busy={thing.busy === "Take the van out of reach"} onClick={thing.set("Take the van out of reach", { outOfReach: true })}>Take the van out of reach</Button>
      <Button data-testid="van-back" busy={thing.busy === "Bring it back"} onClick={thing.set("Bring it back", { outOfReach: false })}>Bring it back</Button>
    </Part>
  );
}

function Line({ data: { line }, take }: Acts) {
  const thing = useThing("line", take);
  return (
    <Part name="The line to Dueslip" thing={thing} state={line.cut ? "Cut. Every desk goes on lending and keeps its loans." : "Up"}>
      <Button data-testid="line-cut" busy={thing.busy === "Cut the line for everyone"} onClick={thing.set("Cut the line for everyone", { cut: true })}>Cut the line for everyone</Button>
      <Button data-testid="line-reconnect" busy={thing.busy === "Reconnect"} onClick={thing.set("Reconnect", { cut: false })}>Reconnect</Button>
    </Part>
  );
}

function Lose({ data: { answersToLose }, take }: Acts) {
  const thing = useThing("lost-answers", take);
  const n = useNumber(5, 1, 100);
  return (
    <Part name="Lost answers" thing={thing} state={answersToLose === 0 ? "Every answer arrives." : `The next ${count(answersToLose, "answer")} will get lost, and the desk sends the same request again.`}>
      <NumberField label="How many" testId="lose-count" field={n} />
      <Button data-testid="lose-answers" disabled={n.value === null || thing.busy !== null} busy={thing.busy !== null} onClick={thing.once("Lose the next answers", { count: n.value })}>Lose the next answers</Button>
    </Part>
  );
}

function Books({ data: { loans, requests } }: { data: Standing }) {
  return (
    <section className="border-t-2 border-foreground pt-3">
      <h2 className="font-semibold">In the desks’ own books</h2>
      <dl className="mt-2 grid grid-cols-[1fr_auto] gap-y-1.5 tabular-nums">
        <Pair name="Loans made">{number(loans.lent)}</Pair>
        <Pair name="Handed in">{number(loans.handedIn)}</Pair>
        <Pair name="Still to be handed in">{number(loans.toHandIn)}</Pair>
        <Pair name="Requests waiting for an answer"><span data-testid="requests-waiting" data-count={requests.waiting}>{number(requests.waiting)}</span></Pair>
        <Pair name="Requests sent more than once">{number(requests.repeated)}</Pair>
      </dl>
    </section>
  );
}
const Pair = ({ name, children }: { name: string; children: ReactNode }) => <><dt className="text-muted-foreground">{name}</dt><dd className="text-right font-semibold">{children}</dd></>;

function Compare({ data: { comparison }, take }: Acts) {
  const thing = useThing("comparison", take);
  const running = comparison?.status === "running";
  return (
    <section className="border-t-2 border-foreground pt-3">
      <h2 className="font-semibold">Compare the books</h2>
      <Quiet className="mt-1">Lending pauses until every request has its answer and the board has counted that far. Then the desks’ books are held against the board, title by title.</Quiet>
      <Button strong data-testid="compare" className="mt-3" busy={running || thing.busy !== null} disabled={running || thing.busy !== null} onClick={thing.once("Compare the books")}>{running ? "Comparing the books" : "Compare the books"}</Button>
      <div className="mt-3"><Under thing={thing} /></div>
      {comparison && <Result comparison={comparison} />}
    </section>
  );
}

const GAVE_UP = { unsettled: "Some requests still have no answer, so there is nothing to compare yet. Is the line cut, or Dueslip away?", "not-counted-yet": "The board hadn’t counted up to the desks’ last loan after a minute. Try again when it says live." };

function Result({ comparison: c }: { comparison: Comparison }) {
  return (
    <div data-testid="comparison" data-id={c.id} data-status={c.status} aria-live="polite" className="mt-5 space-y-4">
      {c.status === "running" && <p>Waiting for the last answers, and for the board to count that far.</p>}
      {c.status === "failed" && <Notice tone="warn">{c.reason ? GAVE_UP[c.reason] : "The books couldn’t be compared."}</Notice>}
      {c.windows.map((w) => <Compared key={w.window} window={w} />)}
      {c.status === "done" && c.toHandIn > 0 && <p className="tabular-nums">{count(c.toHandIn, "more loan")} {c.toHandIn === 1 ? "is" : "are"} still to be handed in.</p>}
    </div>
  );
}

function Compared({ window: w }: { window: ComparedWindow }) {
  return (
    <div data-testid={`comparison-${w.window}`} data-compared={w.titlesCompared} data-not-listed={w.titlesNotListed} data-handed-in={w.handedIn} data-counted={w.counted} data-differ={w.differ} className={cn("border-l-4 bg-card px-4 py-3 tabular-nums", w.differ === 0 ? "border-ok" : "border-error")}>
      <h3 className="font-semibold">{TABS[w.window]}</h3>
      <p>Desks handed in {number(w.handedIn)}. Board counted {number(w.counted)}. <span className={cn("font-semibold", w.differ === 0 ? "text-ok" : "text-error")}>{count(w.differ, "title")} {w.differ === 1 ? "differs" : "differ"}.</span></p>
      <p className="text-sm text-muted-foreground">{count(w.titlesCompared, "title")} compared{w.titlesNotListed > 0 && `; ${count(w.titlesNotListed, "title")} not among the board’s first 1,000, so not compared`}.</p>
      {w.differing.length > 0 && <ul className="mt-1 text-sm">{w.differing.map((d) => <li key={d.titleId}><span className="font-mono">{d.titleId}</span>: handed in {number(d.handedIn)}, counted {number(d.counted)}</li>)}</ul>}
    </div>
  );
}
