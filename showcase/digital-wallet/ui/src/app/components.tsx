import { useId, type ReactNode } from "react";
import { AlertTriangle, ChevronLeft, ChevronRight, RefreshCw } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { cn } from "@/lib/utils";
import { ApiError } from "./api";
import type { Loaded, Paged } from "./context";
import { money, signed, time } from "./format";
import { go } from "./route";
import type { Tone } from "./story";

// Small pieces every screen uses. Status is always colour AND a word (ui-kit).

// The word is the normal text colour in the tinted badge: the kit's status colours alone miss 4.5:1 on their own tint.
const toneClass: Record<Tone, string> = {
  ok: "bg-ok/10 border-ok/40 [--dot:var(--ok)]",
  warn: "bg-warn/10 border-warn/40 [--dot:var(--warn)]",
  error: "bg-error/10 border-error/40 [--dot:var(--error)]",
  info: "bg-info/10 border-info/40 [--dot:var(--info)]",
  pending: "bg-pending/10 border-pending/40 [--dot:var(--pending)]",
};

export function StatusBadge({ tone, children, testId, status }: { tone: Tone; children: ReactNode; testId?: string; status?: string }) {
  return (
    <span data-testid={testId} data-status={status} className={cn("inline-flex items-center gap-1.5 rounded-full border px-2 py-0.5 text-xs font-medium whitespace-nowrap", toneClass[tone])}>
      <span className="size-2 rounded-full bg-(--dot)" aria-hidden />
      {children}
    </span>
  );
}

/** An amount; data-amount has its cents. */
export function Money({ cents, sign = false, className, testId }: { cents: number; sign?: boolean; className?: string; testId?: string }) {
  return <span data-testid={testId} data-amount={cents} className={cn("whitespace-nowrap tabular-nums", className)}>{sign ? signed(cents) : money(cents)}</span>;
}

/** A link inside the app: an address of its own, without loading the page again. */
export function Link({ to, children, ...rest }: { to: string } & React.ComponentProps<"a">) {
  return (
    <a
      {...rest}
      href={to}
      onClick={(e) => {
        if (e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
        e.preventDefault();
        rest.onClick?.(e);
        go(to);
      }}
    >
      {children}
    </a>
  );
}
export const linkStyle = "text-primary underline-offset-4 hover:underline focus-visible:outline-2 focus-visible:outline-ring";

export function Mono({ children, className, title, testId }: { children: ReactNode; className?: string; title?: string; testId?: string }) {
  return (
    <span data-testid={testId} className={cn("font-mono text-xs break-all", className)} title={title}>
      {children}
    </span>
  );
}

/** Somebody's name, as they typed it: however it is written, it stays inside its own box and doesn't turn what follows. */
export function Name({ children, className }: { children: string; className?: string }) {
  return <bdi className={cn("break-words", className)}>{children}</bdi>;
}

/** What went wrong, in words, with the status and code for whoever reports it. */
export function ErrorBanner({ error, testId = "error-banner", what }: { error: unknown; testId?: string; what?: string }) {
  if (!error) return null;
  const e = error instanceof ApiError ? error : null;
  return (
    <div role="alert" data-testid={testId} data-code={e?.code} className="flex items-start gap-2 rounded-md border border-error/50 bg-error/10 px-3 py-2 text-sm">
      <AlertTriangle className="mt-0.5 size-4 shrink-0 text-error" aria-hidden />
      <div className="min-w-0">
        {what && <span className="font-medium">{what}: </span>}
        <span className="font-medium">{e ? `${e.status || ""} ${e.title}`.trim() : "Error"}</span>
        {(!e || e.detail) && ": "}
        <span data-testid={`${testId}-detail`}>{e ? e.detail : String(error)}</span>
        {e?.problem.errors && (
          <ul className="list-disc pl-5">
            {e.problem.errors.map((p) => <li key={`${p.field} ${p.message}`}>{p.field}: {p.message}</li>)}
          </ul>
        )}
        {e?.code && <span className="ml-2 font-mono text-xs text-muted-foreground">{e.code}</span>}
        {e?.traceId && <span className="ml-2 font-mono text-xs text-muted-foreground">trace {e.traceId.slice(0, 12)}…</span>}
      </div>
    </div>
  );
}

export function Section({ title, actions, children, testId }: { title: ReactNode; actions?: ReactNode; children: ReactNode; testId?: string }) {
  const id = useId();
  return (
    <section data-testid={testId} aria-labelledby={id} className="min-w-0 rounded-lg border bg-card">
      <header className="flex flex-wrap items-center justify-between gap-2 border-b px-4 py-2.5">
        <h2 id={id} className="min-w-0 text-sm font-semibold [overflow-wrap:anywhere]">{title}</h2>
        <div className="flex flex-wrap items-center gap-2">{actions}</div>
      </header>
      <div className="p-4">{children}</div>
    </section>
  );
}

export function Empty({ children, testId }: { children: ReactNode; testId?: string }) {
  return <p data-testid={testId} className="py-6 text-center text-sm text-muted-foreground">{children}</p>;
}

/** "Loading…", what went wrong, or that there is nothing: whatever a list without rows has to say. */
export function ListState<T>({ list, empty, testId }: { list: Paged<T>; empty: ReactNode; testId?: string }) {
  if (list.data?.items.length) return null;
  if (list.data) return <Empty testId={testId}>{empty}</Empty>;
  return <Empty>{list.error ? "Can't be read right now." : "Loading…"}</Empty>;
}

export function KeyValue({ rows }: { rows: [string, ReactNode][] }) {
  return (
    <dl className="grid grid-cols-[max-content_1fr] gap-x-4 gap-y-1.5 text-sm">
      {rows.map(([k, v]) => (
        <div key={k} className="contents">
          <dt className="text-muted-foreground">{k}</dt>
          <dd className="min-w-0">{v}</dd>
        </div>
      ))}
    </dl>
  );
}

export function Refresh({ list, testId = "refresh" }: { list: Loaded<unknown>; testId?: string }) {
  return (
    <span className="flex items-center gap-2 text-xs text-muted-foreground">
      {list.at && <span>read {time(new Date(list.at).toISOString())}</span>}
      <Button type="button" size="icon-sm" variant="ghost" aria-label="refresh" data-testid={testId} onClick={() => list.reload()}><RefreshCw /></Button>
    </span>
  );
}

export function Pager<T>({ list, testId }: { list: Paged<T>; testId: string }) {
  if (!list.next && !list.back) return null;
  return (
    <nav aria-label="pages" className="mt-3 flex items-center justify-between text-xs text-muted-foreground">
      <Button type="button" size="sm" variant="outline" disabled={!list.back} data-testid={`${testId}-back`} onClick={() => list.back?.()}><ChevronLeft /> Back</Button>
      <span data-testid={`${testId}-page`}>page {list.number}</span>
      <Button type="button" size="sm" variant="outline" disabled={!list.next} data-testid={`${testId}-next`} onClick={() => list.next?.()}>Next <ChevronRight /></Button>
    </nav>
  );
}

const cell = "px-2 py-1.5 text-left align-top first:pl-0 last:pr-0";

/** A plain table that scrolls sideways in its own box on a narrow screen. */
export function Table({ head, children, testId }: { head: ReactNode[]; children: ReactNode; testId?: string }) {
  return (
    <div className="overflow-x-auto" tabIndex={0} role="group" aria-label="table">
      <table data-testid={testId} className="w-full text-sm">
        <thead>
          <tr className="border-b text-xs text-muted-foreground">{head.map((h, i) => <th key={i} scope="col" className={cn(cell, "font-normal whitespace-nowrap")}>{h}</th>)}</tr>
        </thead>
        <tbody className="divide-y">{children}</tbody>
      </table>
    </div>
  );
}

export function Cell({ children, className, testId }: { children?: ReactNode; className?: string; testId?: string }) {
  return <td data-testid={testId} className={cn(cell, className)}>{children}</td>;
}

interface Aria {
  id: string;
  "aria-invalid"?: true;
  "aria-describedby"?: string;
}

/** A labelled input with a hint, or what is wrong with what was typed. */
export function Field({ id, label, hint, problem, children }: { id: string; label: string; hint?: ReactNode; problem?: string | null; children: (aria: Aria) => ReactNode }) {
  return (
    <div className="space-y-1.5">
      <Label htmlFor={id}>{label}</Label>
      {children({ id, ...(problem ? { "aria-invalid": true } : {}), ...(problem || hint ? { "aria-describedby": `${id}-says` } : {}) })}
      {problem ? (
        <p id={`${id}-says`} role="alert" data-testid={`${id}-problem`} className="text-xs font-medium text-error">{problem}</p>
      ) : (
        hint && <p id={`${id}-says`} className="text-xs text-muted-foreground">{hint}</p>
      )}
    </div>
  );
}
