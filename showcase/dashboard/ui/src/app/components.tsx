import type { ReactNode } from "react";
import { AlertTriangle } from "lucide-react";
import { cn } from "@/lib/utils";
import { ApiError } from "./api";

// Status is always colour AND a word (ui-kit).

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
    <span data-testid={testId} className={cn("inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-xs font-medium whitespace-nowrap", toneClass[tone])}>
      <span className="size-1.5 rounded-full bg-current" aria-hidden />
      {children}
    </span>
  );
}

export function Section({ title, actions, children, testId }: { title: ReactNode; actions?: ReactNode; children: ReactNode; testId?: string }) {
  return (
    <section data-testid={testId} className="rounded-lg border bg-card">
      <header className="flex flex-wrap items-center justify-between gap-2 border-b px-4 py-2.5">
        <h2 className="text-sm font-semibold">{title}</h2>
        <div className="flex items-center gap-2">{actions}</div>
      </header>
      <div className="p-4">{children}</div>
    </section>
  );
}

export function Banner({ tone, children, testId }: { tone: "error" | "warn" | "info"; children: ReactNode; testId: string }) {
  return (
    <div role={tone === "info" ? "status" : "alert"} data-testid={testId} className={cn("flex items-start gap-2 rounded-md border px-3 py-2 text-sm", toneClass[tone])}>
      <AlertTriangle className="mt-0.5 size-4 shrink-0" />
      <div className="min-w-0 flex-1">{children}</div>
    </div>
  );
}

export function ErrorText({ error, testId = "error" }: { error: unknown; testId?: string }) {
  if (!error) return null;
  const e = error instanceof ApiError ? error.problem : null;
  return (
    <p role="alert" data-testid={testId} className="text-sm text-error">
      {e ? `${e.status} ${e.title}: ${e.detail}` : String(error)}
    </p>
  );
}

export function Mono({ children, className, testId }: { children: ReactNode; className?: string; testId?: string }) {
  return <code data-testid={testId} className={cn("font-mono text-xs break-all", className)}>{children}</code>;
}

export function LinkOut({ href, children, testId }: { href: string; children: ReactNode; testId?: string }) {
  return (
    <a data-testid={testId} href={href} target="_blank" rel="noreferrer" className="text-primary underline-offset-2 hover:underline">
      {children}
    </a>
  );
}
