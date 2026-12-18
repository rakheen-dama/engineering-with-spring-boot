import { useEffect, useState } from "react";
import { BookOpen, FileJson, Moon, Sun, TicketCheck } from "lucide-react";
import { get } from "@/app/api";
import { AppProvider, useApp, usePolling } from "@/app/context";
import { BehindTheScenes } from "@/app/Panel";
import { useRoute } from "@/app/hash";
import { cn } from "@/lib/utils";
import type { SystemHealth } from "@/app/types";
import { CheckoutScreen } from "@/screens/Checkout";
import { CrowdScreen } from "@/screens/Crowd";
import { EventScreen } from "@/screens/Event";
import { EventsScreen } from "@/screens/Events";
import { TicketsScreen } from "@/screens/Tickets";

const SCREENS = [
  { id: "events", label: "Events" },
  { id: "tickets", label: "My tickets" },
  { id: "crowd", label: "Crowd (demo)" },
];

export default function App() {
  return (
    <AppProvider>
      <Shell />
    </AppProvider>
  );
}

function Shell() {
  const route = useRoute();
  const { meta, buyer, toasts } = useApp();
  const [theme, setTheme] = useState(() => document.documentElement.getAttribute("data-theme") ?? "light");
  const [health, setHealth] = useState<SystemHealth | null>(null);

  useEffect(() => {
    document.documentElement.setAttribute("data-theme", theme);
    localStorage.setItem("theme", theme);
  }, [theme]);

  usePolling(async () => {
    try {
      setHealth(await get<SystemHealth>("/api/system/health", { background: true }));
    } catch {
      setHealth(null);
    }
  }, 5000, []);

  const screens = SCREENS.filter((s) => s.id !== "crowd" || meta?.demoCrowd === true);
  const down = health ? Object.entries(health.services).filter(([, s]) => s !== "UP").map(([n]) => n) : [];

  return (
    <div className="min-h-screen pb-16">
      <header className="sticky top-0 z-30 border-b bg-card/95 backdrop-blur">
        <div className="mx-auto flex max-w-7xl flex-wrap items-center gap-3 px-4 py-2.5">
          <a href="#/events" className="flex items-center gap-2 font-semibold">
            <TicketCheck className="size-5 text-primary" /> Frontrow
            <span className="hidden text-xs font-normal text-muted-foreground sm:inline">tickets, one seat at a time</span>
          </a>
          <span data-testid="env-badge" className="rounded-full border px-2 py-0.5 font-mono text-xs">{meta?.environment ?? "…"}</span>
          <span
            data-testid="system-health"
            data-status={health?.status ?? "UNKNOWN"}
            title={health ? Object.entries(health.services).map(([n, s]) => `${n}: ${s}`).join("\n") : "unknown"}
            className={cn("rounded-full border px-2 py-0.5 text-xs", down.length ? "border-warn/40 bg-warn/10 text-warn" : "border-ok/30 bg-ok/10 text-ok")}
          >
            {health ? (down.length ? `degraded: ${down.join(", ")} down` : "all services up") : "status unknown"}
          </span>
          <div className="ml-auto flex items-center gap-2">
            <BuyerSwitcher />
            <a className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs text-muted-foreground hover:bg-muted" href="/swagger-ui.html" target="_blank" rel="noreferrer">
              <FileJson className="size-4" /> API
            </a>
            {meta?.lessonUrl && (
              <a className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs text-muted-foreground hover:bg-muted" href={meta.lessonUrl} target="_blank" rel="noreferrer">
                <BookOpen className="size-4" /> Lesson
              </a>
            )}
            <button
              type="button"
              aria-label={theme === "dark" ? "switch to light theme" : "switch to dark theme"}
              data-testid="theme-toggle"
              className="rounded-md p-1.5 hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring"
              onClick={() => setTheme((t) => (t === "dark" ? "light" : "dark"))}
            >
              {theme === "dark" ? <Sun className="size-4" /> : <Moon className="size-4" />}
            </button>
          </div>
        </div>
        <nav className="mx-auto flex max-w-7xl gap-1 px-4" aria-label="screens">
          {screens.map((s) => (
            <a
              key={s.id}
              href={`#/${s.id}`}
              data-testid={`nav-${s.id}`}
              aria-current={route.screen === s.id ? "page" : undefined}
              className={cn(
                "border-b-2 px-3 py-2 text-sm",
                route.screen === s.id ? "border-primary font-medium text-foreground" : "border-transparent text-muted-foreground hover:text-foreground",
              )}
            >
              {s.label}
            </a>
          ))}
        </nav>
      </header>
      <main className="mx-auto max-w-7xl px-4 py-5">
        {route.screen === "event" ? (
          <EventScreen key={`${route.params.get("id")}-${buyer}`} id={route.params.get("id") ?? ""} />
        ) : route.screen === "checkout" ? (
          <CheckoutScreen key={`${route.params.get("order")}-${buyer}`} id={route.params.get("order") ?? ""} />
        ) : route.screen === "tickets" ? (
          <TicketsScreen key={buyer} />
        ) : route.screen === "crowd" ? (
          <CrowdScreen route={route} />
        ) : (
          <EventsScreen />
        )}
      </main>
      <div className="fixed right-4 bottom-14 z-50 flex w-80 flex-col gap-2" aria-live="polite">
        {toasts.map((t) => (
          <div
            key={t.id}
            data-testid="toast"
            className={cn(
              "rounded-md border bg-card px-3 py-2 text-sm shadow-md",
              t.tone === "ok" && "border-ok/40",
              t.tone === "error" && "border-error/40 text-error",
            )}
          >
            {t.text}
          </div>
        ))}
      </div>
      <BehindTheScenes />
    </div>
  );
}

/** Who is buying: one of the demo names, or any other typed in. A name is all there is; nobody logs in. */
function BuyerSwitcher() {
  const { meta, buyer, setBuyer } = useApp();
  const [typed, setTyped] = useState(buyer);
  const name = typed.trim().toLowerCase();
  const valid = /^[a-z0-9][a-z0-9_-]{0,39}$/.test(name);
  const commit = () => (valid ? (setBuyer(name), setTyped(name)) : setTyped(buyer));
  return (
    <label className="flex items-center gap-1.5 text-sm">
      <span className="text-muted-foreground">Buyer</span>
      <input
        data-testid="buyer"
        data-buyer={buyer}
        list="buyers"
        className="h-8 w-28 rounded-md border bg-background px-2 font-mono text-xs aria-invalid:border-error"
        value={typed}
        aria-invalid={!valid}
        title="a-z, 0-9, _ and -; Enter to switch"
        onChange={(e) => {
          setTyped(e.target.value);
          if (meta?.buyers.includes(e.target.value)) setBuyer(e.target.value);
        }}
        onBlur={commit}
        onKeyDown={(e) => e.key === "Enter" && commit()}
      />
      <datalist id="buyers">{(meta?.buyers ?? []).map((b) => <option key={b} value={b} />)}</datalist>
    </label>
  );
}
