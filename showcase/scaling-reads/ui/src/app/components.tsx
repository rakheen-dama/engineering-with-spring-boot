import { type ReactNode } from "react";
import { AlertTriangle, Star } from "lucide-react";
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

/** 4.63 and a star; "no reviews" instead of a zero that nobody gave. */
export function Rating({ rating, reviews, testId }: { rating: number; reviews: number; testId?: string }) {
  if (reviews === 0) return <span className="text-sm text-muted-foreground" data-testid={testId}>no reviews</span>;
  return (
    <span className="inline-flex items-center gap-1 text-sm tabular-nums" data-testid={testId}>
      <Star className="size-3.5 fill-current text-warn" aria-hidden />
      {rating.toFixed(2)}
      <span className="text-muted-foreground">({reviews.toLocaleString("en")} {reviews === 1 ? "review" : "reviews"})</span>
    </span>
  );
}
