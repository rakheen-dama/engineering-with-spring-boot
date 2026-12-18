import { useEffect, useRef, useState, type FormEvent } from "react";
import { FileVideo } from "lucide-react";
import { AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription, AlertDialogFooter, AlertDialogHeader, AlertDialogTitle, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { cn } from "@/lib/utils";
import { Failure, Link, Notice, Words } from "../app/components";
import { useApp, useFacts, useTitle } from "../app/context";
import { useAction, useLive } from "../app/live";
import type { Clip, Limits, Upload as UploadState, Uploads } from "../app/types";
import { ApiError } from "../logic/apiError";
import { dayAndTime, limit, megabytes, plural } from "../logic/format";
import { NOT_THE_SAME, NOT_UPLOADED, said } from "../logic/saying";
import { sameFile, type JobView } from "../logic/uploadJob";
import { alreadyHere, looksRefused, whatsWrong, type Wrong } from "../logic/uploadPlan";

const ACCEPTED = "video/*,.mp4,.mov,.mkv,.webm,.avi,.ts,.mts";

export function Upload() {
  useTitle("Upload");
  const { uploading } = useApp();
  const uploads = useLive<Uploads>("/api/uploads");
  const { job } = uploading;
  useFacts(job?.finished?.facts ?? []);
  // What storage has changed when an upload ends, however it ends.
  const phase = job?.phase;
  const { reload } = uploads;
  useEffect(() => {
    if (phase && phase !== "sending" && phase !== "finishing") void reload();
  }, [phase, reload]);
  const others = uploads.data?.items.filter((c) => c.id !== job?.id || job.phase === "gone") ?? [];

  return (
    <div className="mx-auto max-w-3xl space-y-8">
      <h1 className="text-2xl font-semibold tracking-tight">Upload a clip</h1>
      {job && job.phase !== "gone" && <Sending job={job} />}
      {others.length > 0 && <Unfinished items={others} changed={reload} />}
      <NewUpload limits={uploads.data?.limits ?? null} unfinished={uploads.data?.items.length ?? 0} below={others.length > 0 || (job !== null && job.phase !== "gone")} failed={uploads.error} changed={reload} />
    </div>
  );
}

// ── A new one ──

function NewUpload({ limits, unfinished, below, failed, changed }: { limits: Limits | null; unfinished: number; below: boolean; failed: unknown; changed: () => Promise<void> }) {
  const { uploading } = useApp();
  const [file, setFile] = useState<File | null>(null);
  const [title, setTitle] = useState("");
  const [summary, setSummary] = useState("");
  const [wrong, setWrong] = useState<Wrong>({});
  const [warning, setWarning] = useState<string | null>(null);
  const { busy, error, run, forget } = useAction();
  const input = useRef<HTMLInputElement>(null);
  const lost = error instanceof ApiError && error.status === 0;
  // With the answer lost, the last of the three may be this very one: pressing again goes on with it.
  const full = limits !== null && unfinished >= limits.unfinished && !lost;

  const choose = (chosen: File | null) => {
    setFile(chosen);
    forget();
    setWrong(({ file: _, ...rest }) => (chosen ? { ...rest, file: whatsWrong(chosen, { title: "x", summary: "" }, limits).file } : rest));
    setWarning(null);
    if (chosen) void look(chosen).then((seen) => setWarning(looksRefused(seen, limits)));
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const found = whatsWrong(file, { title, summary }, limits);
    setWrong(found);
    const first = (["file", "title", "summary"] as const).find((f) => found[f]);
    if (first) return document.getElementById(`upload-${first}`)?.focus();
    void run(async () => {
      try {
        await uploading.start(file!, { title, summary });
      } catch (e) {
        // The answer may have got lost on the way: then the upload is on the list.
        await changed();
        throw e;
      }
      setFile(null);
      setTitle("");
      setSummary("");
      setWarning(null);
      if (input.current) input.current.value = "";
    });
  };
  const away = error instanceof ApiError && error.code === "storage-unavailable";

  return (
    <form onSubmit={submit} noValidate aria-labelledby="new-upload" className="space-y-5">
      <h2 id="new-upload" className={cn("text-xl font-semibold tracking-tight", !below && "sr-only")}>A new clip</h2>
      <div className="space-y-1.5">
        <label htmlFor="upload-file" className={cn("flex cursor-pointer items-center gap-4 rounded-md border-2 border-dashed border-foreground/30 bg-card p-5 hover:border-primary has-focus-visible:outline-2 has-focus-visible:outline-offset-2 has-focus-visible:outline-ring", wrong.file && "border-error")}
          onDragOver={(e) => e.preventDefault()} onDrop={(e) => {
            e.preventDefault();
            if (e.dataTransfer.files[0]) choose(e.dataTransfer.files[0]);
          }}>
          <FileVideo className="size-7 shrink-0 text-primary" aria-hidden />
          <span className="min-w-0">
            {file ? <><Words className="font-medium">{file.name}</Words><span className="block text-sm text-muted-foreground">{megabytes(file.size)}. Choose another</span></> : <><span className="font-medium">Choose a video</span><span className="block text-sm text-muted-foreground">or drop it here</span></>}
          </span>
          <input ref={input} id="upload-file" data-testid="upload-file" type="file" accept={ACCEPTED} className="sr-only" aria-invalid={wrong.file ? true : undefined} aria-describedby="file-says limits" onChange={(e) => e.target.files?.[0] && choose(e.target.files[0])} />
        </label>
        <Says id="file-says" wrong={wrong.file} />
        {warning && <Notice tone="warn" testId="looks-refused">{warning}</Notice>}
      </div>
      <div className="space-y-1.5">
        <Label htmlFor="upload-title">Title</Label>
        <Input id="upload-title" data-testid="upload-title" value={title} placeholder="Centring a lump of clay" aria-invalid={wrong.title ? true : undefined} aria-describedby="title-says" onChange={(e) => (setTitle(e.target.value), setWrong((w) => ({ ...w, title: undefined })))} />
        <Says id="title-says" wrong={wrong.title} />
      </div>
      <div className="space-y-1.5">
        <Label htmlFor="upload-summary">What you'll learn, in one line <span className="font-normal text-muted-foreground">(may stay empty)</span></Label>
        <Input id="upload-summary" data-testid="upload-summary" value={summary} placeholder="Where to put your elbows" aria-invalid={wrong.summary ? true : undefined} aria-describedby="summary-says" onChange={(e) => (setSummary(e.target.value), setWrong((w) => ({ ...w, summary: undefined })))} />
        <Says id="summary-says" wrong={wrong.summary} />
      </div>
      {away ? <Notice tone="error" testId="storage-away">{NOT_UPLOADED} Try again in a moment.</Notice> : <Failure error={error} testId="upload-error" after={lost ? "Then press Upload again. It won't be uploaded twice." : undefined} />}
      {!limits && <Failure error={failed} testId="uploads-error" />}
      {full && <Notice tone="warn" testId="too-many">{said(new ApiError(409, "", "", null, { code: "too-many-unfinished" }))}</Notice>}
      <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
        <Button size="lg" type="submit" data-testid="upload-start" disabled={busy || uploading.busy || full}>{busy ? "Opening the upload…" : "Upload"}</Button>
        <p id="limits" data-testid="limits" className="max-w-prose min-w-0 flex-1 basis-64 text-sm text-muted-foreground">
          {uploading.busy ? "One file at a time: the one above is still on its way." : limits && `Up to ${limit(limits.fileBytes)}, ${plural(Math.round(limits.clipSeconds / 60), "minute")} and ${limits.width} × ${limits.height}. MP4, MOV, MKV, WebM, AVI or MPEG-TS.`}
        </p>
      </div>
    </form>
  );
}

const Says = ({ id, wrong }: { id: string; wrong?: string }) => <p id={id} role={wrong ? "alert" : undefined} data-testid={id} className={cn("text-sm font-medium text-error", !wrong && "hidden")}>{wrong}</p>;

/** What the browser itself can tell about the file; null when it can't, which says nothing about the file. */
function look(file: File): Promise<{ seconds: number; width: number; height: number } | null> {
  return new Promise((resolve) => {
    const video = document.createElement("video");
    const url = URL.createObjectURL(file);
    const done = (seen: { seconds: number; width: number; height: number } | null) => {
      clearTimeout(timer);
      video.onloadedmetadata = video.onerror = null;
      video.removeAttribute("src");
      URL.revokeObjectURL(url);
      resolve(seen);
    };
    const timer = setTimeout(() => done(null), 5000);
    video.preload = "metadata";
    video.onloadedmetadata = () => done({ seconds: video.duration, width: video.videoWidth, height: video.videoHeight });
    video.onerror = () => done(null);
    video.src = url;
  });
}

// ── The one on its way ──

function Sending({ job }: { job: JobView }) {
  const { uploading } = useApp();
  const discard = useAction();
  const there = job.parts.filter((p) => p === "sent").length;
  const unreached = job.unreached || (job.error instanceof ApiError && job.error.status === 0);
  const what = { sending: "Uploading", finishing: "Putting it together", done: "Uploaded", stopped: "Stopped", gone: "" }[job.phase];
  return (
    <section aria-labelledby="sending" data-testid="sending" data-phase={job.phase} className="space-y-4 rounded-md border bg-card p-5">
      <header className="flex flex-wrap items-baseline justify-between gap-x-4">
        <h2 id="sending" className="text-lg font-semibold"><Words>{job.title}</Words></h2>
        <p className="text-sm text-muted-foreground tabular-nums" data-testid="sent-so-far">{what}: {megabytes(job.sentBytes)} of {megabytes(job.sizeBytes)}</p>
      </header>
      <Parts parts={job.parts} />
      <p className="text-sm" aria-live="polite">
        {job.already !== null && <span data-testid="already-here">{alreadyHere(job.already, job.parts.length)} </span>}
        <span className="text-muted-foreground tabular-nums">{job.phase === "done" ? "All of it is in storage." : `${there} of ${job.parts.length} sent, three at a time, straight to storage.`}</span>
      </p>
      {job.phase === "stopped" && (
        <Notice tone="error" testId={unreached ? "storage-away" : "upload-stopped"} action={<Button size="sm" data-testid="go-on" onClick={uploading.again}>Go on</Button>}>
          {unreached ? "Storage can't be reached from here. What has arrived stays there, and nothing of it is sent again." : said(job.error)}
        </Notice>
      )}
      <Failure error={discard.error} />
      <div className="flex flex-wrap gap-2">
        {job.phase === "done" ? (
          <>
            <Button asChild><Link to={`/bench/${job.id}`}>Follow it on My bench</Link></Button>
            <Button variant="ghost" onClick={uploading.dismiss}>Close</Button>
          </>
        ) : (
          <Discard title={job.title} discard={() => void discard.run(uploading.discard)} />
        )}
      </div>
    </section>
  );
}

const PART_LOOKS = { waiting: "border border-foreground/40", sending: "border border-primary bg-primary/35 motion-safe:animate-pulse", sent: "bg-primary" };

/** The file as it really travels: one cell a part. */
function Parts({ parts }: { parts: JobView["parts"] }) {
  return (
    <div role="img" aria-label={`${parts.filter((p) => p === "sent").length} of ${parts.length} parts sent, ${parts.filter((p) => p === "sending").length} on their way`}
      className="grid gap-[3px]" style={{ gridTemplateColumns: `repeat(${Math.min(40, parts.length)}, minmax(0, 1fr))` }}>
      {parts.map((state, i) => <span key={i} data-testid={`part-${i + 1}`} data-state={state} title={`part ${i + 1}: ${state}`} className={cn("h-7 rounded-[2px]", PART_LOOKS[state])} />)}
    </div>
  );
}

// ── Those that were left ──

function Unfinished({ items, changed }: { items: Clip[]; changed: () => Promise<void> }) {
  return (
    <section aria-labelledby="unfinished" className="space-y-3">
      <h2 id="unfinished" className="text-xl font-semibold tracking-tight">Unfinished</h2>
      <p className="text-sm text-muted-foreground">Choose the same file to go on. Only what is missing is sent. After a day without a sign of life an upload is discarded.</p>
      <ul className="divide-y border-y">{items.map((c) => <li key={c.id}><UnfinishedRow clip={c} changed={changed} /></li>)}</ul>
    </section>
  );
}

function UnfinishedRow({ clip, changed }: { clip: Clip; changed: () => Promise<void> }) {
  const { client, uploading } = useApp();
  const [other, setOther] = useState<string | null>(null);
  const { busy, error, run } = useAction();
  const input = useRef<HTMLInputElement>(null);

  const goOn = (file: File) => run(async () => {
    setOther(null);
    try {
      const upload = await client.get<UploadState>(`/api/uploads/${clip.id}`);
      if (await sameFile(file, upload)) uploading.goOn(file, upload);
      else setOther(file.name);
    } catch (e) {
      if (e instanceof ApiError && (e.code === "upload-finished" || e.code === "not-found")) await changed();
      throw e;
    }
  });
  const discard = () => run(async () => {
    await client.delete(`/api/uploads/${clip.id}`);
    await changed();
  });
  const away = error instanceof ApiError && error.code === "storage-unavailable";
  return (
    <div data-testid={`unfinished-${clip.id}`} className="space-y-2 py-3">
      <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
        <div className="min-w-0 flex-1 basis-56">
          <Words className="font-medium">{clip.title}</Words>
          <p className="text-sm text-muted-foreground tabular-nums">{clip.sizeBytes !== null && megabytes(clip.sizeBytes)}{clip.upload && `, ${clip.upload.stored} of ${clip.upload.parts} parts reported`}, begun {dayAndTime(clip.createdAt)}</p>
        </div>
        <Button size="sm" variant="outline" disabled={busy || uploading.busy} onClick={() => input.current?.click()}>{busy ? "Comparing…" : "Choose the same file"}</Button>
        <input ref={input} type="file" accept={ACCEPTED} tabIndex={-1} aria-hidden className="hidden" disabled={uploading.busy} onChange={(e) => {
          const file = e.target.files?.[0];
          e.target.value = "";
          if (file) void goOn(file);
        }} />
        <Discard title={clip.title} discard={() => void discard()} small />
      </div>
      {other !== null && <Notice tone="error" testId="not-the-same-file">{NOT_THE_SAME} Nothing was sent. This upload began with another one than “<Words>{other}</Words>”.</Notice>}
      {away ? <Notice tone="error" testId="storage-away">Storage isn't answering, so what is there can't be looked up. Try again in a moment.</Notice> : <Failure error={error} />}
    </div>
  );
}

function Discard({ title, discard, small }: { title: string; discard: () => void; small?: boolean }) {
  return (
    <AlertDialog>
      <AlertDialogTrigger asChild><Button size={small ? "sm" : "default"} variant="outline">Discard</Button></AlertDialogTrigger>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>Discard this upload?</AlertDialogTitle>
          <AlertDialogDescription>What has arrived of “<Words>{title}</Words>” is thrown away. To upload it later, start again from the beginning.</AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>Keep it</AlertDialogCancel>
          <AlertDialogAction onClick={discard}>Discard</AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
