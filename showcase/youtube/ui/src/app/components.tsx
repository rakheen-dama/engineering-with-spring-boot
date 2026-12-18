import { useEffect, useRef, useState, type ReactNode } from "react";
import { CircleAlert, CircleCheck, Info, TriangleAlert, type LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";
import { ApiError } from "../logic/apiError";
import { clock } from "../logic/format";
import { said, type Tone } from "../logic/saying";
import { go } from "./route";

// Small pieces every screen uses. Status is always colour and a word (ui-kit).

const tones: Record<Tone, string> = {
  ok: "bg-ok/10 border-ok/40 [--dot:var(--ok)]",
  warn: "bg-warn/10 border-warn/40 [--dot:var(--warn)]",
  error: "bg-error/10 border-error/40 [--dot:var(--error)]",
  info: "bg-info/10 border-info/40 [--dot:var(--info)]",
  pending: "bg-pending/10 border-pending/40 [--dot:var(--pending)]",
};

export function StatusBadge({ tone, status, children }: { tone: Tone; status: string; children: ReactNode }) {
  return (
    <span data-testid="clip-status" data-status={status} className={cn("inline-flex items-center gap-1.5 rounded-full border px-2 py-0.5 text-xs font-medium tabular-nums", tones[tone])}>
      <span className="size-2 shrink-0 rounded-full bg-(--dot)" aria-hidden />
      {children}
    </span>
  );
}

export const focusRing = "focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring";

/** A link inside the app: an address of its own, without loading the page again. */
export function Link({ to, children, ...rest }: { to: string } & React.ComponentProps<"a">) {
  return (
    <a {...rest} href={to} className={cn(focusRing, rest.className)} onClick={(e) => {
      if (e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
      e.preventDefault();
      go(to);
    }}>
      {children}
    </a>
  );
}
export const textLink = "font-medium text-primary underline-offset-4 hover:underline";

const icons: Record<Tone, LucideIcon> = { ok: CircleCheck, warn: TriangleAlert, error: CircleAlert, info: Info, pending: Info };

/** Something to know, where it matters. Errors interrupt a screen reader; the rest waits its turn. */
export function Notice({ tone = "info", testId, children, action }: { tone?: Tone; testId?: string; children: ReactNode; action?: ReactNode }) {
  const Icon = icons[tone];
  return (
    <div role={tone === "error" ? "alert" : "status"} data-testid={testId} className={cn("flex flex-wrap items-center gap-x-3 gap-y-2 rounded-md border px-3 py-2 text-sm", tones[tone])}>
      <Icon className="size-4 shrink-0 text-(--dot)" aria-hidden />
      <div className="min-w-0 flex-1 basis-48 [overflow-wrap:anywhere]">{children}</div>
      {action}
    </div>
  );
}

/** What went wrong, in words, with the code for whoever reports it. */
export function Failure({ error, testId = "failure", before, after, action }: { error: unknown; testId?: string; before?: string; after?: string; action?: ReactNode }) {
  if (!error) return null;
  const e = error instanceof ApiError ? error : null;
  return (
    <Notice tone="error" testId={testId} action={action}>
      {before && `${before} `}
      {said(error)}
      {after && ` ${after}`}
      {e?.problem.errors?.length ? <ul className="mt-1 list-disc pl-5">{e.problem.errors.map((p) => <li key={p.field + p.message}>{FIELDS[p.field] ?? p.field}: {p.message}</li>)}</ul> : null}
      {e?.code && <span className="ml-2 font-mono text-xs text-muted-foreground">{e.code}</span>}
    </Notice>
  );
}
const FIELDS: Record<string, string> = { sizeBytes: "File", title: "Title", summary: "What you'll learn" };

export function Quiet({ children, testId }: { children: ReactNode; testId?: string }) {
  return <p data-testid={testId} className="py-10 text-center text-sm text-muted-foreground">{children}</p>;
}

/** Somebody's own words: they stay in their box, whichever way they are written. */
export const Words = ({ children, className }: { children: string; className?: string }) => <bdi className={cn("[overflow-wrap:anywhere]", className)}>{children}</bdi>;

/** How far apart the marks of a ruler for this length are: [small, large], in seconds. */
export function marks(seconds: number): [number, number] {
  if (seconds <= 20) return [1, 4];
  if (seconds <= 150) return [4, 20];
  return seconds <= 900 ? [10, 60] : [60, 300];
}

/**
 * The ruler: a clip's length as a workshop would measure it. A longer clip has more marks, not a longer ruler. `at`: where
 * somebody stopped.
 */
export function Ruler({ seconds, at, className }: { seconds: number; at?: number; className?: string }) {
  const [small, large] = marks(seconds);
  const d = Array.from({ length: Math.floor(seconds / small) + 1 }, (_, i) => i * small).map((t) => `M${((t / seconds) * 1000).toFixed(2)} 0V${t % large === 0 ? 10 : 5}`).join("");
  return (
    <span aria-hidden className={cn("relative block h-2.5 border-t border-foreground/50 text-foreground/50", className)}>
      {at !== undefined && <span className="absolute -top-0.5 left-0 h-[3px] bg-primary" style={{ width: `${(at / seconds) * 100}%` }} />}
      <svg viewBox="0 0 1000 10" preserveAspectRatio="none" className="absolute inset-0 size-full overflow-visible" stroke="currentColor"><path d={d} vectorEffect="non-scaling-stroke" /></svg>
      {at !== undefined && <span className="absolute -top-1.5 h-4 w-[3px] -translate-x-1/2 rounded-full bg-primary" style={{ left: `${(at / seconds) * 100}%` }} />}
    </span>
  );
}

/**
 * A clip's still. Its address is signed anew with every answer; the first one is kept, or each poll would fetch the picture
 * again. A newer one is tried when the kept one no longer works (after six hours).
 */
export function Still({ url, className }: { url: string | null; className?: string }) {
  const [kept, setKept] = useState(url);
  const [broken, setBroken] = useState(false);
  const newest = useRef(url);
  newest.current = url;
  useEffect(() => {
    if (url && (!kept || broken) && url !== kept) {
      setKept(url);
      setBroken(false);
    }
    // A broken one waits for the next address, which comes with the next answer.
  }, [url, kept, broken]);
  return (
    <span className={cn("block overflow-hidden rounded-sm", url ? "bg-muted" : "border border-dashed border-foreground/30", className)}>
      {kept && !broken && <img src={kept} alt="" loading="lazy" decoding="async" referrerPolicy="no-referrer" className="size-full object-contain" onError={() => setBroken(true)} />}
    </span>
  );
}

export const Length = ({ seconds }: { seconds: number }) => <span className="text-sm tabular-nums">{clock(seconds)}</span>;
