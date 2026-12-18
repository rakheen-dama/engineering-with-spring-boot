import { useEffect, useState } from "react";
import { BookOpen, ExternalLink, FileJson, HandCoins, LogOut, Moon, Sun } from "lucide-react";
import { Button } from "@/components/ui/button";
import { get } from "@/app/api";
import { ErrorBanner } from "@/app/components";
import { AppProvider, useAction, useApp, useData } from "@/app/context";
import { useRoute, type Route } from "@/app/hash";
import { BehindTheScenes } from "@/app/Panel";
import { useSession } from "@/app/session";
import type { Meta, SystemHealth } from "@/app/types";
import { cn } from "@/lib/utils";
import { DevelopersScreen } from "@/screens/Developers";
import { LedgerScreen } from "@/screens/Ledger";
import { OutsideWorldScreen } from "@/screens/OutsideWorld";
import { PaymentsScreen } from "@/screens/Payments";
import { ReconciliationScreen } from "@/screens/Reconciliation";
import { SignInScreen } from "@/screens/SignIn";

interface Screen {
  id: string;
  label: string;
  show: (route: Route) => React.ReactNode;
}

const SCREENS: Record<"merchant" | "operator", Screen[]> = {
  merchant: [
    { id: "payments", label: "Payments", show: (route) => <PaymentsScreen route={route} /> },
    { id: "developers", label: "Developers", show: (route) => <DevelopersScreen route={route} /> },
  ],
  operator: [
    { id: "reconciliation", label: "Reconciliation", show: () => <ReconciliationScreen /> },
    { id: "ledger", label: "Ledger", show: (route) => <LedgerScreen route={route} /> },
    { id: "outside", label: "Outside world", show: (route) => <OutsideWorldScreen route={route} /> },
  ],
};

export default function App() {
  const { state, ask, signIn, signOut } = useSession();
  const [meta, setMeta] = useState<Meta | null>(null);

  useEffect(() => {
    if (!meta && state.phase !== "asking") get<Meta>("/api/meta", { background: true }).then(setMeta, () => {});
  }, [meta, state]);

  if (state.phase === "in") {
    return (
      <AppProvider key={state.visit} session={state.session} meta={meta}>
        <Shell signOut={signOut} />
      </AppProvider>
    );
  }
  return (
    <div className="min-h-screen">
      <TopBar meta={meta} />
      {state.phase === "out" && <SignInScreen expired={state.expired} signIn={signIn} />}
      {state.phase === "asking" && <p className="p-8 text-center text-sm text-muted-foreground">Loading…</p>}
      {state.phase === "unreachable" && (
        <main className="mx-auto max-w-xl space-y-4 p-8">
          <ErrorBanner error={state.error} />
          <Button data-testid="try-again" onClick={ask}>Try again</Button>
        </main>
      )}
    </div>
  );
}

function Shell({ signOut }: { signOut: () => Promise<void> }) {
  const route = useRoute();
  const { meta, session, toasts } = useApp();
  const screens = SCREENS[session.role].filter((s) => s.id !== "outside" || meta?.demo);
  const screen = screens.find((s) => s.id === route.screen) ?? screens[0];
  const leaving = useAction();

  return (
    <div className="min-h-screen pb-16">
      <TopBar meta={meta} health={<Health />}>
        <span className="text-sm" data-testid="signed-in-as" data-username={session.username}>
          <span className="font-medium">{session.merchant?.name ?? "Finance operator"}</span>{" "}
          <span className="text-muted-foreground">({session.username})</span>
        </span>
        <Button size="sm" variant="outline" data-testid="sign-out" disabled={leaving.busy} onClick={() => leaving.run(signOut)}><LogOut /> Sign out</Button>
      </TopBar>
      <nav className="border-b bg-card" aria-label="screens">
        <div className="mx-auto flex max-w-7xl gap-1 overflow-x-auto px-4">
          {screens.map((s) => (
            <a
              key={s.id}
              href={`#/${s.id}`}
              data-testid={`nav-${s.id}`}
              aria-current={screen.id === s.id ? "page" : undefined}
              className={cn(
                "border-b-2 px-3 py-2 text-sm whitespace-nowrap focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring",
                screen.id === s.id ? "border-primary font-medium text-foreground" : "border-transparent text-muted-foreground hover:text-foreground",
              )}
            >
              {s.label}
            </a>
          ))}
        </div>
      </nav>
      <main className="mx-auto max-w-7xl space-y-4 px-4 py-5">
        <ErrorBanner error={leaving.error} what="Not signed out" testId="sign-out-error" />
        {screen.show(route)}
        <p className="text-xs text-muted-foreground">Times are UTC, as settlement days are.</p>
      </main>
      <div className="fixed right-4 bottom-14 z-50 flex w-80 max-w-[calc(100vw-2rem)] flex-col gap-2" aria-live="polite">
        {toasts.map((t) => (
          <div key={t.id} data-testid="toast" className={cn("rounded-md border bg-card px-3 py-2 text-sm shadow-md", t.tone === "ok" && "border-ok/50", t.tone === "error" && "border-error/50")}>
            {t.text}
          </div>
        ))}
      </div>
      <BehindTheScenes />
    </div>
  );
}

function TopBar({ meta, health, children }: { meta: Meta | null; health?: React.ReactNode; children?: React.ReactNode }) {
  const linkStyle = "inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs text-muted-foreground hover:bg-muted hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring";
  return (
    <header className="border-b bg-card">
      <div className="mx-auto flex max-w-7xl flex-wrap items-center gap-x-3 gap-y-2 px-4 py-2.5">
        <a href="#/" className="flex items-center gap-2 font-semibold">
          <HandCoins className="size-5 text-primary" aria-hidden /> Copperbell
          <span className="hidden text-xs font-normal text-muted-foreground xl:inline">card payments for small shops</span>
        </a>
        <span data-testid="env-badge" className="rounded-full border px-2 py-0.5 font-mono text-xs">{meta?.environment ?? "…"}</span>
        {health}
        <div className="ml-auto flex flex-wrap items-center gap-2">
          {meta?.demoShopUrl && <a className={linkStyle} data-testid="open-demo-shop" href={meta.demoShopUrl} target="_blank" rel="noreferrer"><ExternalLink className="size-4" aria-hidden /> Open the demo shop</a>}
          <a className={linkStyle} href={meta?.apiDocs ?? "/swagger-ui.html"} target="_blank" rel="noreferrer"><FileJson className="size-4" aria-hidden /> API</a>
          {meta?.lessonUrl && <a className={linkStyle} href={meta.lessonUrl} target="_blank" rel="noreferrer"><BookOpen className="size-4" aria-hidden /> Lesson</a>}
          <ThemeToggle />
          {children}
        </div>
      </div>
    </header>
  );
}

function ThemeToggle() {
  const [theme, setTheme] = useState(() => document.documentElement.getAttribute("data-theme") ?? "light");
  const toggle = () => {
    const next = theme === "dark" ? "light" : "dark";
    document.documentElement.setAttribute("data-theme", next);
    localStorage.setItem("theme", next);
    setTheme(next);
  };
  return (
    <Button size="icon-sm" variant="ghost" data-testid="theme-toggle" aria-label={theme === "dark" ? "switch to light theme" : "switch to dark theme"} onClick={toggle}>
      {theme === "dark" ? <Sun /> : <Moon />}
    </Button>
  );
}

/** Asked now and then; often only while something is down. */
function Health() {
  const health = useData<SystemHealth>("/api/system/health", (h) => (h.status === "UP" ? 30_000 : 5000)).data;
  const down = health ? Object.entries(health.services).filter(([, s]) => s !== "UP").map(([name]) => name) : [];
  return (
    <span
      data-testid="system-health"
      data-status={health?.status ?? "UNKNOWN"}
      className={cn("inline-flex items-center gap-1.5 rounded-full border px-2 py-0.5 text-xs", !health ? "" : down.length ? "border-warn/50 bg-warn/10" : "border-ok/40 bg-ok/10")}
    >
      <span className={cn("size-2 rounded-full", !health ? "bg-pending" : down.length ? "bg-warn" : "bg-ok")} aria-hidden />
      {health ? (down.length ? `degraded: ${down.join(", ")} down` : "all services up") : "status unknown"}
    </span>
  );
}
