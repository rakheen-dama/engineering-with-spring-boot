import { useEffect, useState } from "react";
import { BookOpen, FileJson, Moon, Sun, Webhook } from "lucide-react";
import { get } from "@/app/api";
import { AppProvider, useApp, usePolling } from "@/app/context";
import { BehindTheScenes } from "@/app/Panel";
import { useRoute } from "@/app/hash";
import { cn } from "@/lib/utils";
import type { SystemHealth } from "@/app/types";
import { EndpointsScreen } from "@/screens/Endpoints";
import { DeliveriesScreen } from "@/screens/Deliveries";
import { DeadLettersScreen } from "@/screens/DeadLetters";
import { StoreScreen } from "@/screens/Store";
import { DemoMerchantScreen } from "@/screens/DemoMerchant";

const SCREENS = [
  { id: "endpoints", label: "Endpoints" },
  { id: "deliveries", label: "Deliveries" },
  { id: "dead-letters", label: "Dead letters" },
  { id: "store", label: "Store" },
  { id: "demo-merchant", label: "Demo merchant" },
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
  const { meta, account, setAccount, toasts } = useApp();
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

  const screens = SCREENS.filter((s) => s.id !== "demo-merchant" || meta?.demoMerchant !== false);
  const down = health ? Object.entries(health.services).filter(([, s]) => s !== "UP").map(([n]) => n) : [];

  return (
    <div className="min-h-screen pb-16">
      <header className="sticky top-0 z-30 border-b bg-card/95 backdrop-blur">
        <div className="mx-auto flex max-w-7xl flex-wrap items-center gap-3 px-4 py-2.5">
          <a href="#/endpoints" className="flex items-center gap-2 font-semibold">
            <Webhook className="size-5 text-primary" /> Hookline
            <span className="hidden text-xs font-normal text-muted-foreground sm:inline">outbound webhooks</span>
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
            <label className="flex items-center gap-1.5 text-sm">
              <span className="text-muted-foreground">Account</span>
              <select data-testid="account-switcher" className="h-8 rounded-md border bg-background px-2 font-mono text-xs" value={account} onChange={(e) => setAccount(e.target.value)}>
                {(meta?.accounts ?? ["acct_demo", "acct_other"]).map((a) => (
                  <option key={a} value={a}>{a}</option>
                ))}
              </select>
            </label>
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
        {route.screen === "deliveries" ? (
          <DeliveriesScreen route={route} />
        ) : route.screen === "dead-letters" ? (
          <DeadLettersScreen />
        ) : route.screen === "store" ? (
          <StoreScreen />
        ) : route.screen === "demo-merchant" ? (
          <DemoMerchantScreen />
        ) : (
          <EndpointsScreen />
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
