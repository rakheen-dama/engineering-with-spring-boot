import type { ReactNode } from "react";
import { cn } from "@/lib/utils";
import { freshnessLine, WORDS, type Shown } from "../logic/freshness";
import { cloth, initials } from "../logic/spine";
import type { Fresh, Status } from "../logic/types";
import { plainDay } from "../logic/times";
import { go } from "./route";

export const focusRing = "outline-none focus-visible:outline-3 focus-visible:outline-offset-2 focus-visible:outline-ring focus-visible:outline-solid";
export const textLink = cn(focusRing, "rounded-xs font-medium text-ink underline decoration-1 underline-offset-4 hover:decoration-2");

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

/** `busy`: asked for, and not answered yet. It can still be pressed, unless it is `disabled` too. */
export function Button({ strong = false, busy = false, className, children, ...rest }: { strong?: boolean; busy?: boolean } & React.ComponentProps<"button">) {
  return (
    <button type="button" {...rest} aria-busy={busy || undefined}
      className={cn(focusRing, "inline-flex min-h-11 cursor-pointer items-center justify-center gap-2 rounded-md border px-4 py-2 leading-tight font-medium disabled:cursor-default disabled:opacity-55",
        strong ? "border-ink bg-ink text-on-ink hover:brightness-110" : "border-input bg-card hover:bg-muted", busy && "cursor-progress", className)}>
      {children}
    </button>
  );
}

const tones: Record<Shown, string> = { live: "text-ok", "catching-up": "text-info", stopped: "text-warn", offline: "text-error" };

/** How old the figures are: always here, in a word, a colour and a time. */
export function Freshness({ shown, figures, waking = false, testId = "freshness", className }: { shown: Shown; figures: (Pick<Fresh, "zone" | "countedUpTo" | "serverTime"> & { waiting?: number }) | null; waking?: boolean; testId?: string; className?: string }) {
  // Between two answers nobody knows whether it is live or offline, only how old the figures are.
  const asking = waking && figures !== null;
  const state = asking ? "offline" : shown;
  const line = asking ? freshnessLine("offline", figures).replace(/^.*?\. /, "") : freshnessLine(shown, figures);
  return (
    <p className={cn("flex items-baseline gap-2.5", className)}>
      <span className={cn("inline-flex shrink-0 items-baseline gap-1.5 font-semibold", asking ? "text-muted-foreground" : tones[state])}>
        <span aria-hidden className={cn("size-[0.6em] self-center bg-current", state === "live" ? "rounded-full" : state === "offline" ? "rotate-45" : "")} />
        {asking ? "asking again" : WORDS[state]}
      </span>
      <span data-testid={testId} data-state={state} className="min-w-0">{line}</span>
      <span role="status" className="sr-only">{asking || state === "live" ? "" : `The figures: ${WORDS[state]}.`}</span>
    </p>
  );
}

/** A title's spine: its cloth, and the library's label with its initials. */
export const Spine = ({ titleId, title, className }: { titleId: string; title: string | null; className?: string }) => (
  <span aria-hidden className={cn("spine", className)} style={{ background: clothOf(titleId, title) }}>{initials(titleId, title)}</span>
);
export function clothOf(titleId: string, title: string | null) {
  const n = cloth(titleId, title);
  return n === null ? "var(--undyed)" : `var(--cloth-${n})`;
}

export const nameOf = (t: { titleId: string; title: string | null }) => t.title ?? t.titleId;
export const byline = (t: { title: string | null; author: string | null }) => (t.title === null ? "not in the catalogue" : (t.author ?? ""));

const stamps: Record<Status, string> = { open: "text-info", final: "text-ok", incomplete: "text-warn" };
export const statusWords = (status: Status, openUntilDay?: string) => (status === "open" && openUntilDay ? `open until ${plainDay(openUntilDay)}` : status);
/** As the desk stamps it on the slip. */
export const Stamp = ({ status, openUntilDay, testId, className }: { status: Status; openUntilDay?: string; testId?: string; className?: string }) => (
  <span data-testid={testId} className={cn("stamp", stamps[status], className)}>{statusWords(status, openUntilDay)}</span>
);

export const Quiet = ({ children, testId, className }: { children: ReactNode; testId?: string; className?: string }) => <p data-testid={testId} className={cn("max-w-prose text-muted-foreground", className)}>{children}</p>;

/** Something is wrong, or has to be known. */
export const Notice = ({ tone = "error", testId, children }: { tone?: "error" | "warn" | "info"; testId?: string; children: ReactNode }) => (
  <div role={tone === "error" ? "alert" : "status"} data-testid={testId} className={cn("max-w-prose border-l-4 bg-card px-4 py-3 [overflow-wrap:anywhere]", { error: "border-error", warn: "border-warn", info: "border-info" }[tone])}>{children}</div>
);

export const Page = ({ children, className }: { children: ReactNode; className?: string }) => <div className={cn("mx-auto max-w-[88rem] px-4 py-6 sm:px-8", className)}>{children}</div>;
