import type { ReactNode } from "react";
import { CircleAlert, CircleCheck, Info, TriangleAlert, type LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";
import { ApiError, inWords } from "../logic/apiError";
import { go } from "./route";

// Small pieces every screen uses. Status is always colour and a word (ui-kit).

export type Tone = "ok" | "warn" | "error" | "info";
const tones: Record<Tone, string> = { ok: "[--tone:var(--ok)]", warn: "[--tone:var(--warn)]", error: "[--tone:var(--error)]", info: "[--tone:var(--info)]" };
const icons: Record<Tone, LucideIcon> = { ok: CircleCheck, warn: TriangleAlert, error: CircleAlert, info: Info };

export const focusRing = "outline-none focus-visible:outline-3 focus-visible:outline-offset-2 focus-visible:outline-ring focus-visible:outline-solid";
export const textLink = "font-medium underline decoration-paint-front decoration-2 underline-offset-4 hover:decoration-4";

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

/** A kerbstone: its painted top, and its front below. Pressed, it sinks. */
export function Stone({ kind = "plain", busy = false, wide = false, className, children, ...rest }: { kind?: "painted" | "plain"; busy?: boolean; wide?: boolean } & React.ComponentProps<"button">) {
  return (
    <button type="button" {...rest} aria-disabled={busy || rest.disabled || undefined} aria-busy={busy || undefined} disabled={rest.disabled}
      onClick={(e) => !busy && rest.onClick?.(e)}
      className={cn(
        focusRing, "stone inline-flex min-h-12 cursor-pointer items-center justify-center gap-2 rounded px-4 pt-2 pb-2.5 text-base leading-tight font-semibold disabled:cursor-default disabled:opacity-55",
        kind === "painted" ? "bg-paint text-on-paint [--front:var(--paint-front)]" : "bg-stone text-foreground [--front:var(--stone-front)]", wide && "w-full", busy && "cursor-progress", className,
      )}>
      {children}
    </button>
  );
}

/** Something to know, where it matters. Errors interrupt a screen reader; the rest waits its turn. */
export function Notice({ tone = "info", testId, children, action }: { tone?: Tone; testId?: string; children: ReactNode; action?: ReactNode }) {
  const Icon = icons[tone];
  return (
    <div role={tone === "error" ? "alert" : "status"} className={cn("flex flex-wrap items-center gap-x-3 gap-y-2 rounded border-2 border-(--tone) bg-card px-3 py-2.5", tones[tone])}>
      <Icon className="size-5 shrink-0 text-(--tone)" aria-hidden />
      <div data-testid={testId} className="min-w-0 flex-1 basis-48 [overflow-wrap:anywhere]">{children}</div>
      {action}
    </div>
  );
}

/** What went wrong, in words. */
export function Failure({ error, testId = "failure", action }: { error: unknown; testId?: string; action?: ReactNode }) {
  if (!error) return null;
  const errors = error instanceof ApiError ? error.problem.errors : undefined;
  return (
    <Notice tone="error" testId={testId} action={action}>
      {inWords(error)}
      {!!errors?.length && <ul className="mt-1 list-disc pl-5 text-sm">{errors.map((p, i) => <li key={i}>{p.field} {p.message}</li>)}</ul>}
    </Notice>
  );
}

export const Quiet = ({ children, testId, className }: { children: ReactNode; testId?: string; className?: string }) => <p data-testid={testId} className={cn("py-6 text-muted-foreground", className)}>{children}</p>;

/** Small print under or beside something: a word and what it is. */
export const Pairs = ({ children }: { children: ReactNode }) => <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1.5">{children}</dl>;
export const Pair = ({ name, children }: { name: string; children: ReactNode }) => (
  <>
    <dt className="text-muted-foreground">{name}</dt>
    <dd className="min-w-0 [overflow-wrap:anywhere]">{children}</dd>
  </>
);

/** A number plate, as it is screwed to the car. */
export const Plate = ({ children, testId }: { children: string; testId?: string }) => (
  <span className="inline-block rounded-sm border-2 border-[#1c262d] bg-[#fdfdf8] px-2 py-0.5 font-sign text-xl leading-tight tracking-wide whitespace-nowrap text-[#1c262d]"><span data-testid={testId}>{children}</span></span>
);

export interface Painted { from: number; to: number; colour: string; title?: string }

/**
 * The kerb between the road and the pavement, seen from above. Its stones are seconds: what is painted is the time that is
 * left, or who was asked when. The numbers are always beside it in words, so it is hidden from screen readers.
 */
export function Kerb({ stones, painted, edge = false, className }: { stones: number; painted: Painted[]; /** Between the map and the panel: it runs down on a desk, where they are side by side. */ edge?: boolean; className?: string }) {
  const share = (n: number) => `${(Math.min(Math.max(n, 0), stones) / stones) * 100}%`;
  return (
    <div aria-hidden className={cn("kerb relative h-3.5 shrink-0 overflow-hidden bg-stone", edge && "edge md:h-auto md:w-4", className)} style={{ "--stones": stones } as React.CSSProperties}>
      {painted.map((p, i) => <span key={i} title={p.title} className="painted absolute" style={{ "--from": share(p.from), "--long": `calc(${share(p.to)} - ${share(p.from)})`, background: p.colour } as React.CSSProperties} />)}
      <span className="joints absolute inset-0" />
    </div>
  );
}
