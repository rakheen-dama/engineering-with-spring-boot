import { useEffect, useId, useState, useSyncExternalStore, type FormEvent } from "react";
import { ImagePlus } from "lucide-react";
import { cn } from "@/lib/utils";
import { Button, Column, Failure, focusRing, Heading, Link, Notice, textLink } from "../app/components";
import { useApp, useTitle } from "../app/context";
import { ifAway, useAsked } from "../app/live";
import { go } from "../app/route";
import type { Drafts, Limits } from "../app/types";
import { ApiError, inWords, isCode } from "../logic/apiError";
import { STORAGE_AWAY } from "../logic/draftWords";
import { bytes, clock, several, whole } from "../logic/format";
import { sizeOf, type Size } from "../logic/pictureSize";
import { FileGone } from "../logic/uploadJob";
import { ACCEPTED, kindOf, lengthOf, whatsWrong, type Wrong } from "../logic/uploadPlan";

/** contracts/media.md, "Limits". */
const MOST_PIXELS = 51_200_000;
const LONGEST_SIDE = 16_000;
const HEIC = "This photo is in Apple's HEIC format, which we can't read. Export it as JPEG, or set the iPhone's camera to \"Most Compatible\".";

const howLong = (seconds: number) => (seconds > 120 ? several(Math.round(seconds / 60), "minute") : several(seconds, "second"));

export function NewPost() {
  useTitle("New post");
  const { client, composing } = useApp().session;
  const { data } = useAsked<Drafts>((again) => client.get("/api/drafts", again), (_, e) => ifAway(e), "limits");
  const limits = data?.limits ?? null;
  const { file, caption, busy, error } = useSyncExternalStore(composing.subscribe, composing.snapshot);
  const [wrong, setWrong] = useState<Wrong>({});
  const id = useId();
  const length = lengthOf(caption);
  const room = limits?.captionCharacters ?? 2000;

  const choose = (chosen: File) => {
    if (busy) return;
    composing.choose(chosen);
    setWrong((w) => ({ ...w, file: whatsWrong(chosen, "", limits).file }));
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const found = whatsWrong(file, caption, limits);
    setWrong(found);
    if (found.file || found.caption) return document.getElementById(`${id}-${found.file ? "file" : "caption"}`)?.focus();
    void composing.post().then((posted) => posted && window.location.pathname === "/new" && go("/drafts"));
  };

  return (
    <Column className="min-[1024px]:max-w-[1040px]">
      <form onSubmit={submit} noValidate className={cn("grid gap-6", file && "min-[1024px]:grid-cols-[1fr_22rem] min-[1024px]:items-start min-[1024px]:gap-x-10", !file && "min-[1024px]:mx-auto min-[1024px]:w-[680px]")}>
        <div className="min-[1024px]:col-span-full"><Heading>New post</Heading></div>
        <div className="min-w-0 space-y-2">
          <label htmlFor={`${id}-file`} className={cn("-mx-4 block cursor-pointer bg-muted has-focus-visible:outline-3 has-focus-visible:outline-offset-2 has-focus-visible:outline-ring min-[720px]:mx-0", wrong.file && "outline-2 outline-error")}
            onDragOver={(e) => e.preventDefault()} onDrop={(e) => {
              e.preventDefault();
              if (e.dataTransfer.files[0]) choose(e.dataTransfer.files[0]);
            }}>
            {file ? <Preview key={`${file.name} ${file.lastModified} ${file.size}`} file={file} /> : <span className="grid aspect-[4/3] max-h-[40dvh] w-full place-content-center justify-items-center gap-3 text-center"><ImagePlus className="size-9" strokeWidth={1.5} aria-hidden /><span className="font-display text-xl">Choose a photo or a video</span></span>}
            {file && <span className="flex flex-wrap items-baseline justify-between gap-x-4 bg-card px-4 py-2 text-sm"><span className="min-w-0 truncate">{file.name}, {bytes(file.size)}</span><span className={textLink}>Choose another</span></span>}
            <input id={`${id}-file`} data-testid="new-file" type="file" accept={ACCEPTED} disabled={busy} className="sr-only" aria-invalid={Boolean(wrong.file) || undefined} aria-describedby={`${id}-file-says ${id}-limits`} onChange={(e) => e.target.files?.[0] && choose(e.target.files[0])} />
          </label>
          <p id={`${id}-file-says`} role={wrong.file ? "alert" : undefined} data-testid="file-says" className="font-medium text-error empty:hidden">{wrong.file}</p>
          {file && <Doubts key={`${file.name} ${file.lastModified} ${file.size}`} file={file} limits={limits} />}
          <p id={`${id}-limits`} data-testid="limits" className="text-sm text-muted-foreground">{limits && `Photos up to ${bytes(limits.photoBytes)} in JPEG, PNG or WebP. Videos up to ${bytes(limits.videoBytes)}, ${howLong(limits.videoSeconds)} and 1920 × 1080.`}</p>
        </div>
        <div className="min-w-0 space-y-6">
          <div className="space-y-2">
            <label htmlFor={`${id}-caption`} className="flex items-baseline justify-between gap-4 font-medium">Caption <span className={cn("text-sm font-normal tabular-nums", length > room ? "text-error" : "text-muted-foreground")}>{length > room - 200 ? `${whole(length)} of ${whole(room)}` : "may stay empty"}</span></label>
            <textarea id={`${id}-caption`} data-testid="new-caption" value={caption} rows={4} readOnly={busy} aria-invalid={Boolean(wrong.caption) || undefined} aria-describedby={`${id}-caption-says`} onChange={(e) => {
              composing.write(e.target.value);
              setWrong((w) => ({ ...w, caption: undefined }));
            }} className={cn(focusRing, "block w-full resize-y rounded-md border border-field bg-card px-3 py-2.5", wrong.caption && "border-2 border-error")} />
            <p id={`${id}-caption-says`} role={wrong.caption ? "alert" : undefined} data-testid="caption-says" className="font-medium text-error empty:hidden">{wrong.caption}</p>
          </div>
          <NotPosted error={error} />
          <Button type="submit" look="main" busy={busy} data-testid="new-post" className="w-full min-[720px]:w-auto min-[720px]:min-w-40">{busy ? "Posting" : "Post"}</Button>
        </div>
      </form>
    </Column>
  );
}

function NotPosted({ error }: { error: unknown }) {
  if (!error) return null;
  const testId = isCode(error, "storage-unavailable") ? "storage-away" : isCode(error, "too-many-drafts") ? "too-many-drafts" : "post-failed";
  if (testId === "too-many-drafts") return <Failure error={error} testId={testId}><Link to="/drafts" className={textLink}>Go to my drafts</Link></Failure>;
  if (error instanceof FileGone || testId === "storage-away") return <Notice tone="error" testId={testId}>{whyNotPosted(error)}</Notice>;
  return <Failure error={error} testId={testId}>{error instanceof ApiError && error.maybeLater && "Press Post again. It won't be posted twice."}</Failure>;
}

function whyNotPosted(error: unknown): string {
  if (error instanceof FileGone) return "This file can't be read any more. Choose it again.";
  return isCode(error, "storage-unavailable") ? STORAGE_AWAY : inWords(error);
}

/** The same, wherever its owner is by now. */
export function NotPostedElsewhere() {
  const { composing } = useApp().session;
  const { error, caption } = useSyncExternalStore(composing.subscribe, composing.snapshot);
  if (!error) return null;
  return (
    <Notice tone="error" testId="not-posted" className="pointer-events-auto shadow-lg shadow-black/25" action={<Link to="/new" className="inline-flex min-h-10 items-center rounded-md border border-field px-5 font-medium hover:bg-muted">Go back to it</Link>}>
      <span className="font-medium">{caption.trim() ? `“${caption.trim().slice(0, 40)}${caption.trim().length > 40 ? "…" : ""}”` : "Your post"} isn't posted.</span> {whyNotPosted(error)}
    </Notice>
  );
}

/** The file as it is, from this computer. Not if it is so large that showing it would take all memory. */
function Preview({ file }: { file: File }) {
  const [url, setUrl] = useState<string | null>(null);
  const [cannot, setCannot] = useState(false);
  const video = kindOf(file) === "video";
  useEffect(() => {
    let made: string | null = null;
    let gone = false;
    void (video ? Promise.resolve(null) : sizeOf(file).catch(() => null)).then((size) => {
      if (gone) return;
      if (size && size.width * size.height > MOST_PIXELS) return setCannot(true);
      setUrl((made = URL.createObjectURL(file)));
    });
    return () => {
      gone = true;
      if (made) URL.revokeObjectURL(made);
    };
  }, [file, video]);
  // Small enough that the caption and Post are on the screen with it.
  const look = "mx-auto max-h-[32dvh] w-full object-contain min-[1024px]:max-h-[58dvh]";
  if (cannot) return <span data-testid="no-preview" className="grid aspect-[3/1] place-items-center px-4 text-center text-muted-foreground">There is no preview of this file.</span>;
  if (!url) return <span className="block h-[32dvh] min-[1024px]:h-[58dvh]" />;
  return video ? <video src={url} muted playsInline preload="metadata" onError={() => setCannot(true)} className={look} /> : <img src={url} alt="The photo you chose" onError={() => setCannot(true)} className={look} />;
}

/** What can be told before anything is sent. Only a warning: what the file really is, processing finds out. */
function Doubts({ file, limits }: { file: File; limits: Limits | null }) {
  const [size, setSize] = useState<(Size & { seconds?: number }) | null>(null);
  const kind = kindOf(file);
  useEffect(() => {
    let gone = false;
    void (kind === "video" ? look(file) : sizeOf(file)).catch(() => null).then((s) => !gone && setSize(s));
    return () => void (gone = true);
  }, [file, kind]);
  let doubt: string | null = null;
  if (/hei[cf]$/i.test(file.type) || /\.hei[cf]$/i.test(file.name)) doubt = HEIC;
  else if (size && kind === "photo" && (size.width * size.height > MOST_PIXELS || Math.max(size.width, size.height) > LONGEST_SIDE)) doubt = `This photo has ${whole(size.width)} × ${whole(size.height)} pixels. Photos over 50 megapixels, or 16,000 pixels on a side, are refused.`;
  else if (size?.seconds && limits && size.seconds > limits.videoSeconds + 0.5) doubt = `This video is ${clock(size.seconds)} long. Videos over ${clock(limits.videoSeconds)} are refused.`;
  else if (size && kind === "video" && (Math.max(size.width, size.height) > 1920 || Math.min(size.width, size.height) > 1080)) doubt = `This video has ${size.width} × ${size.height} pixels. Videos over 1920 × 1080 are refused.`;
  return doubt && <Notice tone="warn" testId="looks-refused">{doubt}</Notice>;
}

/** What the browser can tell about a video; null when it can't, which says nothing about the file. */
function look(file: File): Promise<(Size & { seconds: number }) | null> {
  return new Promise((resolve) => {
    const video = document.createElement("video");
    const url = URL.createObjectURL(file);
    const done = (seen: (Size & { seconds: number }) | null) => {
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
