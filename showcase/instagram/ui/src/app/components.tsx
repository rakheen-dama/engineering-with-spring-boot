import { useEffect, useRef, type ReactNode } from "react";
import { CircleAlert, CircleCheck, Info, TriangleAlert, type LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";
import { ApiError, inWords } from "../logic/apiError";
import type { PartState } from "../logic/uploadPlan";
import { go } from "./route";

// Small pieces every screen uses. Status is always colour and a word (ui-kit).

export const focusRing = "outline-none focus-visible:outline-3 focus-visible:outline-offset-2 focus-visible:outline-ring focus-visible:outline-solid";
export const textLink = "underline decoration-field decoration-1 underline-offset-4 hover:decoration-2";

/** A link inside the app: an address of its own, without loading the page again. */
export function Link({ to, children, onClick, ...rest }: { to: string } & React.ComponentProps<"a">) {
  return (
    <a {...rest} href={to} className={cn(focusRing, rest.className)} onClick={(e) => {
      if (e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
      e.preventDefault();
      onClick?.(e);
      go(to);
    }}>
      {children}
    </a>
  );
}

const looks = {
  main: "bg-primary text-primary-foreground hover:bg-primary/88",
  plain: "border border-field bg-card hover:bg-muted",
  quiet: "px-0! text-muted-foreground underline decoration-field underline-offset-4 hover:text-foreground",
};

/** While it is busy it can still be focused and says so; a press does nothing. */
export function Button({ look = "plain", busy = false, className, children, onClick, ...rest }: { look?: keyof typeof looks; busy?: boolean } & React.ComponentProps<"button">) {
  return (
    <button type="button" {...rest} aria-disabled={busy || rest.disabled || undefined} aria-busy={busy || undefined}
      onClick={(e) => (busy ? e.preventDefault() : onClick?.(e))}
      className={cn(focusRing, "inline-flex min-h-11 cursor-pointer items-center justify-center gap-2 rounded-md px-5 font-medium disabled:cursor-default disabled:opacity-55", looks[look], busy && "cursor-progress", className)}>
      {children}
    </button>
  );
}

export type Tone = "ok" | "warn" | "error" | "info";
const tones: Record<Tone, string> = { ok: "[--tone:var(--ok)]", warn: "[--tone:var(--warn)]", error: "[--tone:var(--error)]", info: "[--tone:var(--info)]" };
const icons: Record<Tone, LucideIcon> = { ok: CircleCheck, warn: TriangleAlert, error: CircleAlert, info: Info };

/** Something to know, where it matters. Errors interrupt a screen reader; the rest waits its turn. */
export function Notice({ tone = "info", testId, children, action, className }: { tone?: Tone; testId?: string; children: ReactNode; action?: ReactNode; className?: string }) {
  const Icon = icons[tone];
  return (
    <div role={tone === "error" ? "alert" : "status"} data-testid={testId} className={cn("flex flex-wrap items-center gap-x-3 gap-y-2 rounded-md bg-card px-4 py-3", tones[tone], className)}>
      <Icon className="size-5 shrink-0 text-(--tone)" aria-hidden />
      <div className="min-w-0 flex-1 basis-48 [overflow-wrap:anywhere]">{children}</div>
      {action}
    </div>
  );
}

/** What went wrong, in words. */
export function Failure({ error, testId = "failure", action, children }: { error: unknown; testId?: string; action?: ReactNode; children?: ReactNode }) {
  if (!error) return null;
  const errors = error instanceof ApiError ? error.problem.errors : undefined;
  return (
    <Notice tone="error" testId={testId} action={action}>
      {inWords(error)} {children}
      {!!errors?.length && <ul className="mt-1 list-disc pl-5 text-sm">{errors.map((p, i) => <li key={i}>{p.field}: {p.message}</li>)}</ul>}
    </Notice>
  );
}

export const Quiet = ({ children, testId, className }: { children: ReactNode; testId?: string; className?: string }) => <p data-testid={testId} className={cn("py-6 text-muted-foreground", className)}>{children}</p>;

/** The column every screen but the feed's pictures keeps to. */
export const Column = ({ children, className }: { children: ReactNode; className?: string }) => <div className={cn("mx-auto w-full max-w-[680px] px-4 py-6 min-[720px]:px-0 min-[720px]:py-10", className)}>{children}</div>;
export const Heading = ({ children }: { children: ReactNode }) => <h1 className="font-display text-3xl tracking-tight min-[720px]:text-4xl">{children}</h1>;

/**
 * A scale of stops, one for each part of a file: on its line while it waits, half up while it is on its way, up when it has
 * arrived. What it says is always beside it in words.
 */
export function Stops({ stops, share = () => 1, testId }: { stops: PartState[]; /** Of a part that is on its way, how much has gone. */ share?: (part: number) => number; testId?: (part: number) => string }) {
  return (
    <div aria-hidden className={cn("flex flex-wrap items-end gap-y-1.5", stops.length > 120 ? "gap-x-px" : "gap-x-[3px]")}>
      {stops.map((state, i) => (
        <span key={i} data-testid={testId?.(i + 1)} data-state={state} className="relative h-4 min-w-[3px] flex-1 border-b-2 border-field">
          <span className={cn("absolute bottom-0 left-0 bg-primary transition-[height] duration-300", state === "waiting" ? "h-0" : state === "sending" ? "h-1/2" : "h-full")} style={{ width: state === "sending" ? `${share(i + 1) * 100}%` : "100%" }} />
        </span>
      ))}
    </div>
  );
}

/** Calls `near` when it comes near the window, and again after every change of `when` for as long as it is. */
export function Near({ near, when }: { near: () => void; when: unknown }) {
  const mark = useRef<HTMLDivElement>(null);
  const latest = useRef(near);
  useEffect(() => void (latest.current = near));
  useEffect(() => {
    const watcher = new IntersectionObserver(([e]) => e.isIntersecting && latest.current(), { rootMargin: "1200px 0px" });
    watcher.observe(mark.current!);
    return () => watcher.disconnect();
  }, [when]);
  return <div ref={mark} aria-hidden className="h-px" />;
}
