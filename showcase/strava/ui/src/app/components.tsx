import { type ReactNode } from "react";
import { CircleAlert, CircleCheck, Info, TriangleAlert, type LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";
import { ApiError } from "../logic/apiError";
import { markOf, visibleName } from "../logic/names";
import { go } from "./route";

// Small pieces every screen uses. Status is always colour and a word (ui-kit).

export type Tone = "ok" | "warn" | "error" | "info";
const tones: Record<Tone, string> = {
  ok: "border-ok/50 [--tone:var(--ok)]", warn: "border-warn/50 [--tone:var(--warn)]", error: "border-error/50 [--tone:var(--error)]", info: "border-info/50 [--tone:var(--info)]",
};
const icons: Record<Tone, LucideIcon> = { ok: CircleCheck, warn: TriangleAlert, error: CircleAlert, info: Info };

export const focusRing = "focus-visible:outline-3 focus-visible:outline-offset-2 focus-visible:outline-ring";
export const textLink = "font-medium text-primary underline underline-offset-4 decoration-1 hover:decoration-2";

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

/** Something to know, where it matters. Errors interrupt a screen reader; the rest waits its turn. */
export function Notice({ tone = "info", testId, children, action }: { tone?: Tone; testId?: string; children: ReactNode; action?: ReactNode }) {
  const Icon = icons[tone];
  return (
    <div role={tone === "error" ? "alert" : "status"} data-testid={testId} className={cn("flex flex-wrap items-center gap-x-3 gap-y-2 border-l-4 bg-card px-3 py-2.5 text-sm", tones[tone])}>
      <Icon className="size-4 shrink-0 text-(--tone)" aria-hidden />
      <div className="min-w-0 flex-1 basis-48 [overflow-wrap:anywhere]">{children}</div>
      {action}
    </div>
  );
}

/** What went wrong, in words. */
export function Failure({ error, testId = "failure", before, action }: { error: unknown; testId?: string; before?: string; action?: ReactNode }) {
  if (!error) return null;
  const e = error instanceof ApiError ? error : null;
  return (
    <Notice tone="error" testId={testId} action={action}>
      {before && `${before} `}
      {e ? e.detail || "Something went wrong on our side." : "Something went wrong on this page."}
      <Problems errors={e?.problem.errors} />
    </Notice>
  );
}

export const Problems = ({ errors }: { errors?: { field: string; message: string }[] }) =>
  errors?.length ? <ul className="mt-1 list-disc pl-5">{errors.map((p, i) => <li key={i}><span className="font-mono text-xs">{p.field}</span> {p.message}</li>)}</ul> : null;

export const Quiet = ({ children, testId }: { children: ReactNode; testId?: string }) => <p data-testid={testId} className="py-8 text-muted-foreground">{children}</p>;

/** Somebody's own words: they stay in their place, whichever way they are written. */
export const Name = ({ athlete, className }: { athlete: { athleteId: string; name?: string }; className?: string }) => <bdi className={cn("[overflow-wrap:anywhere]", className)}>{visibleName(athlete)}</bdi>;

export const paintOf = (athleteId: string) => `var(--paint-${markOf(athleteId).colour})`;

const FORMS = [
  <path key="0" d="M17 6.5v13" strokeWidth="5" />,
  <path key="1" d="M14.5 7v12M20.5 7v12" strokeWidth="3" />,
  <circle key="2" cx="17.5" cy="13" r="2.2" strokeWidth="3.6" />,
  <path key="3" d="M12.5 18 22 8" strokeWidth="4.5" />,
];

/**
 * A smit mark. Where Fellmark's fells are, every flock has its own: a colour and a stroke, painted on the fleece, so that a
 * sheep can be told from far away. Here every athlete has one, and their routes are painted in its colour.
 */
export function Mark({ athleteId, className }: { athleteId: string; className?: string }) {
  const { form } = markOf(athleteId);
  return (
    <svg viewBox="0 0 32 28" className={cn("h-8 w-9 shrink-0", className)} aria-hidden>
      <path d="M12 20v6M16 21v5M22 21v5M25.500 19v7" stroke="var(--hoof)" strokeWidth="2" strokeLinecap="round" />
      <path d="M9 9.500a4 4 0 0 1 5-4 5 5 0 0 1 8-.4 4.600 4.600 0 0 1 6.600 4.300 4.500 4.500 0 0 1 .4 7.600 4.500 4.500 0 0 1-6.500 4 5 5 0 0 1-7.500.3 4.600 4.600 0 0 1-6.500-3.800 4.400 4.400 0 0 1 .5-8Z" fill="var(--fleece)" stroke="var(--hoof)" strokeWidth="1.200" />
      <path d="M9.500 8.500C7 7 3.500 8 2.800 11.500c-.5 2.600 1.200 4.300 3.200 4.100 2.300-.2 4-2.800 3.500-7.100Z" fill="var(--hoof)" />
      <g stroke={paintOf(athleteId)} strokeLinecap="round" fill="none">{FORMS[form]}</g>
    </svg>
  );
}

/** One of a few, for a question with a short answer. Native radio buttons, so the arrow keys work. */
export function Choice<T extends string>({ label, name, value, options, onChange, className }: {
  label: string; name: string; value: T; options: { value: T; text: ReactNode; testId?: string }[]; onChange: (value: T) => void; className?: string;
}) {
  return (
    <fieldset className={cn("min-w-0", className)}>
      <legend className="sr-only">{label}</legend>
      <div className="flex flex-wrap gap-x-1 gap-y-1">
        {options.map((o) => (
          <label key={o.value} data-testid={o.testId} className="cursor-pointer rounded-full px-3.5 py-1.5 text-sm font-medium text-muted-foreground hover:text-foreground has-checked:bg-foreground has-checked:text-background has-focus-visible:outline-3 has-focus-visible:outline-offset-2 has-focus-visible:outline-ring">
            <input type="radio" name={name} value={o.value} checked={value === o.value} onChange={() => onChange(o.value)} className="sr-only" />
            {o.text}
          </label>
        ))}
      </div>
    </fieldset>
  );
}

/** A figure with its unit: the figure is what one looks for. */
export const Figure = ({ value, unit, label, testId, data }: { value: string; unit?: string; label: string; testId?: string; data?: number }) => (
  <div className="min-w-0">
    <dt className="text-sm text-muted-foreground">{label}</dt>
    <dd data-testid={testId} data-value={data} className="text-2xl leading-tight font-semibold tracking-tight whitespace-nowrap tabular-nums">{value}{unit && <span className="ml-1 text-sm font-normal tracking-normal text-muted-foreground">{unit}</span>}</dd>
  </div>
);
