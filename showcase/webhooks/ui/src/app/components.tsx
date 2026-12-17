import { useState, type ReactNode } from "react";
import { Copy, Check, AlertTriangle } from "lucide-react";
import { cn } from "@/lib/utils";
import { ApiError } from "./api";

// Small pieces every screen uses. Status is always colour AND a word (ui-kit).

export type Tone = "ok" | "warn" | "error" | "info" | "pending";

const toneClass: Record<Tone, string> = {
  ok: "bg-ok/10 text-ok border-ok/30",
  warn: "bg-warn/10 text-warn border-warn/30",
  error: "bg-error/10 text-error border-error/30",
  info: "bg-info/10 text-info border-info/30",
  pending: "bg-pending/10 text-pending border-pending/30",
};

export function StatusBadge({ tone, children, testId }: { tone: Tone; children: ReactNode; testId?: string }) {
  return (
    <span
      data-testid={testId}
      className={cn("inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-xs font-medium whitespace-nowrap", toneClass[tone])}
    >
      <span className="size-1.5 rounded-full bg-current" aria-hidden />
      {children}
    </span>
  );
}

export function Mono({ children, className, title, testId }: { children: ReactNode; className?: string; title?: string; testId?: string }) {
  return (
    <span data-testid={testId} className={cn("font-mono text-xs break-all", className)} title={title}>
      {children}
    </span>
  );
}

export function CopyButton({ value, label = "Copy", testId }: { value: string; label?: string; testId?: string }) {
  const [done, setDone] = useState(false);
  return (
    <button
      type="button"
      data-testid={testId}
      className="inline-flex items-center gap-1 rounded-md border px-2 py-1 text-xs hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring"
      onClick={() => {
        navigator.clipboard?.writeText(value).catch(() => {});
        setDone(true);
        setTimeout(() => setDone(false), 1500);
      }}
    >
      {done ? <Check className="size-3" /> : <Copy className="size-3" />}
      {done ? "Copied" : label}
    </button>
  );
}

export function JsonView({ text, testId }: { text: string; testId?: string }) {
  let pretty = text;
  try {
    pretty = JSON.stringify(JSON.parse(text), null, 2);
  } catch {
    /* not JSON: show as is */
  }
  return (
    <details open className="rounded-md border bg-muted/50">
      <summary className="cursor-pointer px-3 py-1.5 text-xs text-muted-foreground">JSON</summary>
      <pre data-testid={testId} className="max-h-72 overflow-auto px-3 pb-3 font-mono text-xs leading-relaxed">
        {pretty}
      </pre>
    </details>
  );
}

export function ErrorBanner({ error, testId = "error-banner" }: { error: unknown; testId?: string }) {
  if (!error) return null;
  const e = error instanceof ApiError ? error : null;
  return (
    <div role="alert" data-testid={testId} className="flex items-start gap-2 rounded-md border border-error/40 bg-error/10 px-3 py-2 text-sm text-error">
      <AlertTriangle className="mt-0.5 size-4 shrink-0" />
      <div>
        <span className="font-medium">{e ? `${e.status} ${e.title}` : "Error"}</span>
        {": "}
        <span data-testid={`${testId}-detail`}>{e ? e.detail : String(error)}</span>
        {e?.traceId && <span className="ml-2 text-xs opacity-80">trace {e.traceId.slice(0, 12)}…</span>}
      </div>
    </div>
  );
}

export function Section({ title, actions, children, testId }: { title: ReactNode; actions?: ReactNode; children: ReactNode; testId?: string }) {
  return (
    <section data-testid={testId} className="rounded-lg border bg-card">
      <header className="flex items-center justify-between gap-2 border-b px-4 py-2.5">
        <h2 className="text-sm font-semibold">{title}</h2>
        <div className="flex items-center gap-2">{actions}</div>
      </header>
      <div className="p-4">{children}</div>
    </section>
  );
}

export function Empty({ children }: { children: ReactNode }) {
  return <p className="py-6 text-center text-sm text-muted-foreground">{children}</p>;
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
