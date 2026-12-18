import { useRef } from "react";
import { ArrowLeft, Check, Circle, Loader, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { Failure, focusRing, Link, Notice, Quiet, StatusBadge, textLink, Words } from "../app/components";
import { useApp, useFacts, useTitle } from "../app/context";
import { useLive } from "../app/live";
import { useStages } from "../app/uploading";
import type { Clip, Processing, Step, Steps } from "../app/types";
import { ApiError } from "../logic/apiError";
import { clock, megabytes, timeOfDay, took } from "../logic/format";
import { nothingSeen, onItsWay, outage, seen, statusWord, stepWord } from "../logic/saying";
import { looks } from "../player/Trail";

/** One of the maker's clips: how far it is, live, and afterwards how it went. */
export function OwnClip({ id }: { id: string }) {
  const { uploading } = useApp();
  const job = uploading.job?.id === id ? uploading.job : null;
  const { data: clip, error, reload } = useLive<Clip>(`/api/clips/${id}`, (c, e) => (c ? (onItsWay(c.status) ? 1000 : null) : e instanceof ApiError && e.maybeLater ? 2000 : null));
  useStages(job?.phase, reload);
  // A run may begin, and end, between two looks at the clip, so both are asked for as long as the clip is on its way.
  const asking = clip !== null && onItsWay(clip.status);
  const answer = useLive<Steps>(asking ? `/api/clips/${id}/steps` : null, () => 1000);
  const before = useRef(nothingSeen);
  if (asking) before.current = seen(before.current, answer.error ? null : answer.data, answer.error);
  const live = before.current;
  const run: Processing | null = clip?.processing ?? live.steps;

  useTitle(clip?.title ?? "My bench");
  useFacts([...(clip?.facts ?? []), ...(live.steps?.facts ?? [])], run?.workflowId ?? null);

  if (error instanceof ApiError && error.status === 404) return <Quiet testId="not-found">There is no such clip on your bench. <Link to="/bench" className={textLink}>Back to My bench</Link></Quiet>;
  if (!clip) return error ? <Failure error={error} /> : <Quiet>Getting the clip…</Quiet>;

  const word = statusWord(clip, run);
  const trouble = outage(clip.status, live);
  return (
    <article className="mx-auto max-w-4xl space-y-8">
      <header className="space-y-3">
        <Link to="/bench" className="inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground"><ArrowLeft className="size-4" aria-hidden /> My bench</Link>
        <div className="flex flex-wrap items-start justify-between gap-x-6 gap-y-3">
          <h1 className="min-w-0 text-2xl leading-tight font-semibold tracking-tight"><Words>{clip.title}</Words></h1>
          <StatusBadge tone={word.tone} status={clip.status}>{word.text}</StatusBadge>
          <span className="sr-only" aria-live="polite">{statusWord(clip).text}</span>
        </div>
        {clip.summary && <p className="max-w-prose"><Words>{clip.summary}</Words></p>}
        <p className="text-sm text-muted-foreground tabular-nums">
          {clip.sizeBytes !== null && megabytes(clip.sizeBytes)}{clip.lengthSeconds !== null && `, ${clock(clip.lengthSeconds)} long`}
        </p>
        {clip.status === "ready" && <Button asChild><Link to={`/clips/${id}`} data-testid="watch-it">Watch it</Link></Button>}
      </header>

      <Failure error={error} before="This is how far it was." />
      {clip.refusal && <Notice tone="error" testId="refusal" action={<Link to="/upload" className={textLink}>Upload another file</Link>}>{clip.refusal.text}</Notice>}
      {trouble && <Notice tone="warn" testId={trouble.testId}>{trouble.text}</Notice>}
      {clip.status === "unfinished" && (job?.phase === "sending" || job?.phase === "finishing") && (
        <Notice testId="still-unfinished" action={<Link to="/upload" className={textLink}>Look at it</Link>}>
          It is being uploaded from this page: {job.parts.filter((p) => p === "sent").length} of {job.parts.length} parts are there.
        </Notice>
      )}
      {clip.status === "unfinished" && job?.phase !== "sending" && job?.phase !== "finishing" && (
        <Notice tone="warn" testId="still-unfinished" action={<Link to="/upload" className={textLink}>Go on with it</Link>}>
          {clip.upload && `${clip.upload.stored} of ${clip.upload.parts} parts are reported. `}Nobody sees this clip until all of it is uploaded.
        </Notice>
      )}
      {run && <StepList steps={run.steps} />}
      {run?.pieces && <PieceMap run={run} />}
      {!run && clip.status === "uploaded" && !trouble && <p className="text-sm text-muted-foreground">Storage announces the file within seconds. Then the steps appear here.</p>}
    </article>
  );
}

const STEP_ICONS = { waiting: Circle, running: Loader, done: Check, failed: X };

function StepList({ steps }: { steps: Step[] }) {
  return (
    <ol className="grid gap-y-2 sm:grid-cols-5" aria-label="Steps">
      {steps.map((s) => {
        const Icon = STEP_ICONS[s.state];
        const time = s.endedAt ? (s.startedAt ? took(Date.parse(s.endedAt) - Date.parse(s.startedAt)) : `at ${timeOfDay(s.endedAt)}`) : s.startedAt ? `since ${timeOfDay(s.startedAt)}` : "";
        return (
          <li key={s.step} data-testid={`step-${s.step}`} data-state={s.state} className={cn("flex items-center gap-2 border-l-4 py-1 pl-3 sm:block sm:border-t-4 sm:border-l-0 sm:pt-2 sm:pl-0",
            { waiting: "border-border text-muted-foreground", running: "border-primary", done: "border-foreground/70", failed: "border-error" }[s.state])}>
            <span className="flex items-center gap-1.5 text-sm font-medium"><Icon className={cn("size-4 shrink-0", s.state === "running" && "text-primary motion-safe:animate-spin", s.state === "failed" && "text-error")} aria-hidden /> {stepWord(s)}<span className="sr-only">, {s.state}</span></span>
            <span className="text-xs text-muted-foreground tabular-nums sm:block">{s.state === "failed" ? "refused here" : time}</span>
          </li>
        );
      })}
    </ol>
  );
}

/** One row a quality, one cell a piece, along the clip's length. Done twice: somebody's work was lost, and the cell says so. */
function PieceMap({ run }: { run: Processing }) {
  const pieces = run.pieces!;
  const twice = pieces.tries - pieces.total;
  const count = run.qualities[0]?.pieces.length ?? 0;
  const wide = { gridTemplateColumns: `repeat(${count}, minmax(0.75rem, 1fr))` };
  return (
    <section aria-labelledby="pieces" className="space-y-3">
      <header className="flex flex-wrap items-baseline justify-between gap-x-4">
        <h2 id="pieces" className="text-lg font-semibold">Pieces</h2>
        <p className="text-sm text-muted-foreground tabular-nums" data-testid="piece-count">{pieces.done} of {pieces.total} done, {pieces.tries === 1 ? "1 try" : `${pieces.tries} tries`}{run.state === "finished" && twice > 0 ? `, ${twice} more than needed` : ""}</p>
      </header>
      <div className="flex gap-3">
        <div className="grid shrink-0 grid-rows-[1.25rem_repeat(var(--rows),1.75rem)] gap-y-1 text-sm" style={{ "--rows": run.qualities.length } as React.CSSProperties}>
          <span />
          {run.qualities.map((q) => <span key={q.name} className="self-center tabular-nums">{q.name}</span>)}
        </div>
        <div tabIndex={0} role="group" aria-label="The map, a cell for every 4 seconds" className={cn("min-w-0 flex-1 overflow-x-auto pb-2", focusRing)}>
          <div aria-hidden className="grid h-5 gap-x-[3px] text-xs text-muted-foreground tabular-nums" style={wide}>
            {Array.from({ length: count }, (_, i) => <span key={i} className="overflow-visible whitespace-nowrap">{i % 5 === 0 ? clock(i * 4) : ""}</span>)}
          </div>
          {run.qualities.map((q) => {
            const look = looks[q.name];
            const done = q.pieces.filter((p) => p.state === "done").length;
            return (
              <div key={q.name} role="img" aria-label={`${q.name}: ${done} of ${q.pieces.length} pieces done, ${q.pieces.filter((p) => p.tries > 1).length} of them tried more than once`} className="mt-1 grid h-7 gap-x-[3px]" style={wide}>
                {q.pieces.map((p, i) => (
                  <span key={i} data-testid={`piece-${q.name}-${i + 1}`} data-state={p.state} data-tries={p.tries} title={`${q.name}, ${clock(i * 4)}: ${p.state}${p.tries > 1 ? `, try ${p.tries}` : ""}`}
                    className={cn("grid place-items-center rounded-[2px] text-xs font-semibold", p.state === "waiting" && "border border-foreground/35", p.state === "running" && "border-2 border-primary motion-safe:animate-pulse", p.state === "done" && (q.name === "240p" ? "text-[#0b1120]" : "text-background"))}
                    style={p.state === "done" ? { background: look.color } : undefined}>
                    {p.tries > 1 ? `${p.tries}×` : ""}
                  </span>
                ))}
              </div>
            );
          })}
        </div>
      </div>
      <ul className="flex flex-wrap gap-x-5 gap-y-1 text-sm text-muted-foreground">
        <Key look="border border-foreground/35">waiting</Key>
        <Key look="border-2 border-primary">being transcoded</Key>
        <Key look="bg-(--q-480)">done</Key>
        {pieces.tries > pieces.total || run.qualities.some((q) => q.pieces.some((p) => p.tries > 1)) ? <li>2×: it took a second try</li> : null}
      </ul>
    </section>
  );
}

const Key = ({ look, children }: { look: string; children: string }) => <li className="flex items-center gap-1.5"><span aria-hidden className={cn("size-3.5 rounded-[2px]", look)} /> {children}</li>;
