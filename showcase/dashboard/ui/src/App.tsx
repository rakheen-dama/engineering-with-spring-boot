import { useEffect, useState } from "react";
import { LayoutDashboard, Moon, Sun } from "lucide-react";
import { TooltipProvider } from "@/components/ui/tooltip";
import { ConfirmDialog } from "@/app/ConfirmDialog";
import { AppProvider } from "@/app/context";
import { useRoute } from "@/app/hooks";
import { BehindTheScenes } from "@/app/Panel";
import { ActionDrawer } from "@/screens/ActionDrawer";
import { Docs, QaReport } from "@/screens/Docs";
import { Home } from "@/screens/Home";
import { Logs } from "@/screens/Logs";

export default function App() {
  return (
    <AppProvider>
      <TooltipProvider delayDuration={200}>
        <Shell />
      </TooltipProvider>
    </AppProvider>
  );
}

function Shell() {
  const route = useRoute();
  const [theme, setTheme] = useState(() => document.documentElement.getAttribute("data-theme") ?? "light");
  useEffect(() => {
    document.documentElement.setAttribute("data-theme", theme);
    try {
      localStorage.setItem("theme", theme);
    } catch {
      // storage denied: the toggle still works for this page
    }
  }, [theme]);

  const [screen, id, arg] = route;
  return (
    <div className="min-h-screen pb-16">
      <header className="sticky top-0 z-30 border-b bg-card/95 backdrop-blur">
        <div className="mx-auto flex max-w-7xl items-center gap-3 px-4 py-2.5">
          <a href="#/" className="flex items-center gap-2 font-semibold">
            <LayoutDashboard className="size-5 text-primary" /> Showcase
          </a>
          <span className="rounded-full border px-2 py-0.5 font-mono text-xs" data-testid="env-badge">dashboard</span>
          <span className="hidden text-xs text-muted-foreground sm:inline">one app at a time · 127.0.0.1:31000</span>
          <div className="ml-auto flex items-center gap-2">
            <a className="rounded-md px-2 py-1 text-xs text-muted-foreground hover:bg-muted" href="/swagger-ui.html" target="_blank" rel="noreferrer">API</a>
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
      </header>
      <main className="mx-auto max-w-7xl px-4 py-5">
        {screen === "logs" && id && (arg === "local" || arg === "k3d") ? (
          <Logs id={id} env={arg} />
        ) : screen === "docs" && id && arg ? (
          <Docs id={id} doc={arg} />
        ) : screen === "qa" && id ? (
          <QaReport id={id} />
        ) : (
          <Home />
        )}
      </main>
      <ActionDrawer />
      <ConfirmDialog />
      <BehindTheScenes />
    </div>
  );
}
