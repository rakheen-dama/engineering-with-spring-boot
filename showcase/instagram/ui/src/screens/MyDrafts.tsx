import { useEffect, useId, useRef, useState, useSyncExternalStore, type ReactNode } from "react";
import { cn } from "@/lib/utils";
import { Button, Column, Failure, Heading, Link, Notice, Quiet, Stops, textLink } from "../app/components";
import { isWeb, useApp, useCopies, useFacts, useTitle, type Shown } from "../app/context";
import { DRAFT_EVERY_MS, ifAway, useAction, useAsked, useRepeat } from "../app/live";
import type { Draft, Drafts, Steps } from "../app/types";
import { ApiError, isAway, isCode } from "../logic/apiError";
import { inProgress, said, STORAGE_AWAY, wantsSteps } from "../logic/draftWords";
import { ago, bytes, several } from "../logic/format";
import { FileGone, type JobView } from "../logic/uploadJob";
import { ACCEPTED, partRange } from "../logic/uploadPlan";

const NAMES: Record<Draft["status"], string> = { uploading: "Not finished", finishing: "Arriving", uploaded: "Uploaded", processing: "Being made", posted: "Posted", refused: "Refused" };
const TONES: Record<Draft["status"], string> = { uploading: "text-warn", finishing: "text-info", uploaded: "text-info", processing: "text-info", posted: "text-ok", refused: "text-error" };

export function MyDrafts() {
  useTitle("My drafts");
  const { client, drafts: book, uploads } = useApp().session;
  const jobs = useSyncExternalStore(uploads.subscribe, uploads.snapshot);
  const drafts = useSyncExternalStore(book.subscribe, book.all);
  const { data, error, reload } = useAsked<Drafts>(async (again) => {
    const ticket = book.asking();
    const answer = await client.get<Drafts>("/api/drafts", again);
    book.listed(answer.items, ticket);
    return answer;
  }, (_, e) => (book.all().some((d) => d.status === "uploading" && !jobs.has(d.id)) ? DRAFT_EVERY_MS : ifAway(e)), "drafts"); // one that isn't sent from here may be from another tab
  useCopies(drafts.find((d) => d.status === "posted")?.postId ?? null);
  return (
    <Column className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <Heading>My drafts</Heading>
        <Link to="/new" className="inline-flex min-h-11 items-center rounded-md border border-field bg-card px-5 font-medium hover:bg-muted">New post</Link>
      </div>
      {isAway(error) ? <Notice tone="warn" testId="not-answering" action={<Button className="min-h-10" onClick={() => void reload()}>Try again</Button>}>Your drafts aren't answering. {drafts.length > 0 && "This is how they were."}</Notice> : <Failure error={error} />}
      {!data && !error && drafts.length === 0 && <Quiet className="late">Getting your drafts.</Quiet>}
      {data && drafts.length === 0 && <Quiet testId="no-drafts">Nothing is on its way. What you post is here until it is in your followers' feeds, and for a while after.</Quiet>}
      <ul className="space-y-4">{drafts.map((d) => <Row key={d.id} draft={d} />)}</ul>
    </Column>
  );
}

function Row({ draft }: { draft: Draft }) {
  const { session, meta } = useApp();
  const { client, uploads, drafts: book } = session;
  const job = useSyncExternalStore(uploads.subscribe, uploads.snapshot).get(draft.id);
  // How it is, every 2 s while it is in our hands.
  useRepeat(async () => {
    try {
      book.heard(await client.get<Draft>(`/api/drafts/${draft.id}`, true));
    } catch (e) {
      if (isCode(e, "not-found")) book.gone(draft.id);
    }
  }, () => DRAFT_EVERY_MS, inProgress(draft) ? draft.id : null);
  const long = wantsSteps(draft, performance.now() - book.since(draft.id));
  const { data: steps, error: stepsError } = useAsked<Steps>((again) => client.get(`/api/drafts/${draft.id}/steps`, again), () => DRAFT_EVERY_MS, long ? draft.id : null);

  const run: Shown[] = inProgress(draft) && isWeb(meta?.temporalUrl) ? [{ key: "run", text: "This draft's run in Temporal", href: `${meta.temporalUrl}/media-${draft.id}` }] : [];
  useFacts([...draft.facts, ...(steps?.facts ?? []), ...run]);

  const status = job && job.phase !== "stopped" ? (job.phase === "finishing" ? "finishing" : "sending") : draft.status;
  const fileGone = job?.error instanceof FileGone;
  const pieces = draft.status === "processing" ? steps?.pieces : null;
  return (
    <li data-testid={`draft-${draft.id}`} data-status={draft.status} data-post={draft.postId ?? undefined} className="space-y-3 rounded-md bg-card p-4">
      <div className="flex items-baseline justify-between gap-4">
        <p dir="auto" className={cn("line-clamp-2 min-w-0 font-medium [overflow-wrap:anywhere]", !draft.caption && "text-muted-foreground")}>{draft.caption || "No caption"}</p>
        <p className={cn("shrink-0 font-medium", status === "sending" ? "text-info" : TONES[draft.status])}>{status === "sending" ? "Uploading" : NAMES[draft.status]}</p>
      </div>
      {job ? <Sending job={job} /> : (
        <p data-testid={draft.status === "refused" ? "refusal" : "draft-says"} data-reason={draft.refusal?.reason} role="status" className="max-w-[60ch]">{said(draft, steps, stepsError)}</p>
      )}
      {pieces && (
        <div data-testid="pieces" data-done={pieces.done} data-total={pieces.total}>
          <Stops stops={Array.from({ length: pieces.total }, (_, i) => (i < pieces.done ? "sent" : "waiting"))} />
        </div>
      )}
      <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
        {draft.status === "uploading" && (!job || fileGone) && <GoOn draft={draft} />}
        {draft.status === "posted" && draft.postId && <Link to={`/posts/${draft.postId}`} data-testid="see-post" className={cn(textLink, "py-2 font-medium")}>See your post</Link>}
        {(draft.status === "uploading" || draft.status === "refused") && <Discard draft={draft} />}
        <p className="ml-auto text-sm text-muted-foreground">{draft.kind === "photo" ? "Photo" : "Video"}, {bytes(draft.sizeBytes)}, {ago(draft.createdAt)}</p>
      </div>
    </li>
  );
}

// ── On its way from this page ──

function Sending({ job }: { job: JobView }) {
  const { uploads } = useApp().session;
  const there = job.parts.filter((p) => p === "sent").length;
  const sent = (part: number) => {
    const [from, to] = partRange(part, job.sizeBytes, job.partBytes);
    return (job.under.get(part) ?? 0) / (to - from);
  };
  return (
    <div className="space-y-3">
      <div role="progressbar" aria-label="Uploaded" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round((job.sentBytes / job.sizeBytes) * 100)}>
        <Stops stops={job.parts} share={sent} testId={(n) => `part-${n}`} />
      </div>
      <p data-testid="sent-so-far" className="text-sm text-muted-foreground tabular-nums">{bytes(job.sentBytes)} of {bytes(job.sizeBytes)} sent{job.parts.length > 1 && `, ${there} of ${several(job.parts.length, "part")} arrived`}</p>
      {job.phase === "finishing" && job.unanswered > 1 && <Notice testId="still-asking" className="border border-field">All of it is there, but Halfstop isn't answering. Keep this page open: we keep asking.</Notice>}
      {job.phase === "stopped" && <Notice tone="warn" testId="upload-stopped" className="border border-field" action={!(job.error instanceof FileGone) && <Button className="min-h-10" data-testid="try-again" onClick={() => uploads.again(job.id)}>Try again</Button>}>{whyStopped(job)}</Notice>}
    </div>
  );
}

function whyStopped({ error, unreached }: JobView): ReactNode {
  if (error instanceof FileGone) return "This file was changed or moved on this computer, so the rest of it can't be read. Choose it again as it was, or discard this and post the new one.";
  if (unreached || isCode(error, "storage-unavailable")) return STORAGE_AWAY;
  if (error instanceof ApiError && error.status === 0) return "Halfstop didn't answer. Nothing is lost, try again.";
  if (isAway(error)) return `${(error as ApiError).message} Nothing is lost.`;
  return error instanceof ApiError ? error.message : "The upload stopped. Nothing is lost, try again.";
}

// ── After a break ──

/** The browser can't open the file again by itself, so its owner chooses it once more. */
function GoOn({ draft }: { draft: Draft }) {
  const { uploads } = useApp().session;
  const { busy, error, run, forget } = useAction();
  const [another, setAnother] = useState(false);
  const input = useRef<HTMLInputElement>(null);
  const id = useId();
  const choose = (file: File) => {
    setAnother(false);
    forget();
    void run(async () => {
      try {
        setAnother(!(await uploads.goOn(draft.id, file)));
      } finally {
        if (input.current) input.current.value = ""; // the same file can be chosen again
      }
    });
  };
  return (
    <>
      <label htmlFor={id} className="inline-flex min-h-11 cursor-pointer items-center rounded-md bg-primary px-5 font-medium text-primary-foreground hover:bg-primary/88 has-focus-visible:outline-3 has-focus-visible:outline-offset-2 has-focus-visible:outline-ring">
        {busy ? "Comparing it" : "Choose the same file to go on"}
        <input ref={input} id={id} data-testid="go-on" type="file" accept={ACCEPTED} disabled={busy} className="sr-only" onChange={(e) => e.target.files?.[0] && choose(e.target.files[0])} />
      </label>
      {another && <div className="order-last w-full"><Notice tone="error" testId="not-the-same-file" className="border border-field">This isn't the same file. Choose the one this post began with; nothing was sent.</Notice></div>}
      {Boolean(error) && <div className="order-last w-full">{error instanceof FileGone ? <Notice tone="error" testId="go-on-failed" className="border border-field">This file can't be read. Choose it again.</Notice> : isCode(error, "storage-unavailable") ? <Notice tone="error" testId="storage-away" className="border border-field">{STORAGE_AWAY}</Notice> : <Failure error={error} testId="go-on-failed" />}</div>}
    </>
  );
}

/** So long the second press doesn't count: a double click is one press. */
const SETTLES_MS = 500;

/** One that was refused goes at once: there is nothing to lose. One with parts that arrived asks once more. */
function Discard({ draft }: { draft: Draft }) {
  const { uploads } = useApp().session;
  const { busy, error, run } = useAction();
  const [asks, setAsks] = useState<"no" | "in a moment" | "yes">("no");
  useEffect(() => {
    if (asks === "no") return;
    const timer = asks === "yes" ? setTimeout(() => setAsks("no"), 6000) : setTimeout(() => setAsks("yes"), SETTLES_MS);
    return () => clearTimeout(timer);
  }, [asks]);
  const sure = draft.status === "refused" || asks === "yes";
  return (
    <>
      <Button look="quiet" busy={busy || asks === "in a moment"} data-testid="discard" onClick={(e) => (sure && e.detail < 2 ? void run(() => uploads.discard(draft.id)) : setAsks("in a moment"))} className={cn(asks !== "no" && "font-medium text-error", "cursor-pointer")}>{asks === "no" ? "Discard" : "Discard it for good"}</Button>
      {Boolean(error) && <div className="order-last w-full"><Failure error={error} testId="discard-failed" /></div>}
    </>
  );
}
