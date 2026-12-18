import { useEffect, useState } from "react";
import { BookOpen, FileJson, Moon, Sun, WalletMinimal } from "lucide-react";
import { Button } from "@/components/ui/button";
import { get } from "@/app/api";
import { Bell } from "@/app/Bell";
import { ErrorBanner, Link } from "@/app/components";
import { AppProvider, useApp, useData } from "@/app/context";
import { keep } from "@/app/keep";
import { BehindTheScenes } from "@/app/Panel";
import { go, routeOf, usePath, type Route } from "@/app/route";
import { useSession, type Acting } from "@/app/session";
import { AccountSwitcher, Chooser } from "@/app/Switcher";
import type { Meta, SystemHealth } from "@/app/types";
import { cn } from "@/lib/utils";
import { BooksScreen } from "@/screens/Books";
import { MoneyScreen } from "@/screens/MoneyInOut";
import { OutsideWorldScreen } from "@/screens/OutsideWorld";
import { StoryScreen } from "@/screens/Story";
import { WalletScreen } from "@/screens/Wallet";

export default function App() {
  const { session, switchTo } = useSession();
  const [meta, setMeta] = useState<Meta | null>(null);
  const [unreachable, setUnreachable] = useState<unknown>(null);

  // Again for each choice until it is there: choosing somebody drops whatever was under way.
  useEffect(() => {
    if (meta) return;
    let timer: ReturnType<typeof setTimeout>;
    let gone = false;
    const ask = () =>
      get<Meta>("/api/meta", { background: true }).then(
        (m) => !gone && (setMeta(m), setUnreachable(null)),
        (e) => {
          if (gone) return;
          setUnreachable(e);
          timer = setTimeout(ask, 5000);
        },
      );
    ask();
    return () => {
      gone = true;
      clearTimeout(timer);
    };
  }, [meta, session.visit]);

  return (
    <AppProvider key={session.visit} acting={session.acting} meta={meta}>
      <Shell switchTo={switchTo} lost={session.lost} unreachable={meta ? null : unreachable} />
    </AppProvider>
  );
}

const NAV: { path: string; screen: Route["screen"]; label: string; role: Acting["role"] | "anyone" }[] = [
  { path: "/", screen: "wallet", label: "Wallet", role: "person" },
  { path: "/money", screen: "money", label: "Money in and out", role: "person" },
  { path: "/books", screen: "books", label: "Books", role: "operator" },
  { path: "/outside", screen: "outside", label: "Outside world", role: "anyone" },
];

function Shell({ switchTo, lost, unreachable }: { switchTo: (acting: Acting) => void; lost: boolean; unreachable: unknown }) {
  const { acting, meta, toasts } = useApp();
  const path = usePath();
  const route = routeOf(path);
  const misplaced = acting?.role === "operator" && route.screen === "wallet"; // the operator has no wallet
  useEffect(() => {
    if (misplaced) go("/books", true);
  }, [misplaced]);
  const choosing = !acting && route.screen !== "outside" && route.screen !== "nowhere"; // the page itself asks who it is
  const nav = NAV.filter((n) => (n.role === "anyone" ? meta?.demo : n.role === acting?.role));

  return (
    <div className="min-h-screen pb-16">
      <TopBar switchTo={switchTo} choosing={choosing} />
      {nav.length > 0 && (
        <nav className="border-b bg-card" aria-label="screens">
          <div className="mx-auto flex max-w-7xl gap-1 overflow-x-auto px-4">
            {nav.map((n) => {
              const here = route.screen === n.screen;
              return (
                <Link
                  key={n.path}
                  to={n.path}
                  data-testid={`nav-${n.screen}`}
                  aria-current={here ? "page" : undefined}
                  className={cn(
                    "border-b-2 px-3 py-2 text-sm whitespace-nowrap focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring",
                    here ? "border-primary font-medium text-foreground" : "border-transparent text-muted-foreground hover:text-foreground",
                  )}
                >
                  {n.label}
                </Link>
              );
            })}
          </div>
        </nav>
      )}
      <main className="mx-auto max-w-7xl space-y-4 px-4 py-5">
        <ErrorBanner error={unreachable} testId="unreachable" />
        {!misplaced && <Screen route={route} path={path} switchTo={switchTo} lost={lost} />}
        <p className="text-xs text-muted-foreground">Times are UTC.</p>
      </main>
      <div className="fixed right-4 bottom-14 z-50 flex w-80 max-w-[calc(100vw-2rem)] flex-col gap-2" aria-live="polite">
        {toasts.map((t) => <div key={t.id} data-testid="toast" className="rounded-md border border-ok/50 bg-card px-3 py-2 text-sm shadow-md">{t.text}</div>)}
      </div>
      <BehindTheScenes />
    </div>
  );
}

function Screen({ route, path, switchTo, lost }: { route: Route; path: string; switchTo: (acting: Acting) => void; lost: boolean }) {
  const { acting, meta } = useApp();
  if (route.screen === "nowhere") return <p data-testid="nowhere" className="py-8 text-center text-sm">There is no such page. <Link to="/" className="text-primary underline">Go to the start.</Link></p>;
  if (route.screen === "outside") return meta?.demo === false ? <p className="py-8 text-center text-sm">There is no outside world to play with here.</p> : <OutsideWorldScreen />;
  if (!acting) return <Chooser switchTo={switchTo} lost={lost} />;
  switch (route.screen) {
    case "wallet":
      return <WalletScreen />;
    case "money":
      return <MoneyScreen />;
    case "books":
      return <BooksScreen />;
    case "story":
      return <StoryScreen key={path} kind={route.kind} id={route.id} />;
  }
}

function TopBar({ switchTo, choosing }: { switchTo: (acting: Acting) => void; choosing: boolean }) {
  const { acting, meta } = useApp();
  const linkStyle =
    "inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs text-muted-foreground hover:bg-muted hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring";
  return (
    <header className="border-b bg-card">
      <div className="mx-auto flex max-w-7xl flex-wrap items-center gap-x-3 gap-y-2 px-4 py-2.5">
        <Link to="/" className="flex items-center gap-2 font-semibold focus-visible:outline-2 focus-visible:outline-ring">
          <WalletMinimal className="size-5 text-primary" aria-hidden /> Pennywell
        </Link>
        <span data-testid="env-badge" className="rounded-full border px-2 py-0.5 font-mono text-xs">{meta?.environment ?? "…"}</span>
        <Health />
        <div className="ml-auto flex flex-wrap items-center gap-2">
          <a className={linkStyle} href={meta?.apiDocs ?? "/swagger-ui.html"} target="_blank" rel="noreferrer">
            <FileJson className="size-4" aria-hidden /> API
          </a>
          {meta?.lessonUrl && (
            <a className={linkStyle} data-testid="lesson" href={meta.lessonUrl} target="_blank" rel="noreferrer">
              <BookOpen className="size-4" aria-hidden /> Lesson
            </a>
          )}
          <ThemeToggle />
          {acting?.role === "person" && <Bell />}
          {!choosing && meta?.accountSwitcher !== false && <AccountSwitcher switchTo={switchTo} />}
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
    keep("localStorage", "theme", next);
    setTheme(next);
  };
  return (
    <Button size="icon-sm" variant="ghost" data-testid="theme-toggle" aria-label={theme === "dark" ? "switch to light theme" : "switch to dark theme"} onClick={toggle}>
      {theme === "dark" ? <Sun /> : <Moon />}
    </Button>
  );
}

/** Asked now and then; more often only while something is down. */
function Health() {
  const health = useData<SystemHealth>("/api/system/health", (h) => (h.status === "UP" ? 30_000 : 5000), { alone: true }).data;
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
