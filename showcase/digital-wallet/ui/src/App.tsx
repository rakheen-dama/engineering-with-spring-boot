import { useEffect, useState } from "react";
import { BookOpen, FileJson, Moon, Sun, WalletMinimal } from "lucide-react";
import { Button } from "@/components/ui/button";

// The shell: the top bar, and where the screens will go. Addresses are paths (/movements/mv_...), which the gateway
// answers with this page.

interface Meta {
  environment: string;
  lessonUrl: string;
  apiDocs: string;
  demo: boolean;
  accountSwitcher: boolean;
}

export default function App() {
  const [meta, setMeta] = useState<Meta | null>(null);

  useEffect(() => {
    fetch("/api/meta")
      .then((response) => (response.ok ? (response.json() as Promise<Meta>) : null))
      .then(setMeta, () => {});
  }, []);

  return (
    <div className="min-h-screen">
      <TopBar meta={meta} />
      <main className="mx-auto max-w-7xl px-4 py-5">
        <p className="text-sm text-muted-foreground">The screens aren't built yet.</p>
      </main>
    </div>
  );
}

function TopBar({ meta }: { meta: Meta | null }) {
  const linkStyle =
    "inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs text-muted-foreground hover:bg-muted hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring";
  return (
    <header className="border-b bg-card">
      <div className="mx-auto flex max-w-7xl flex-wrap items-center gap-x-3 gap-y-2 px-4 py-2.5">
        <a href="/" className="flex items-center gap-2 font-semibold">
          <WalletMinimal className="size-5 text-primary" aria-hidden /> Pennywell
        </a>
        <span data-testid="env-badge" className="rounded-full border px-2 py-0.5 font-mono text-xs">{meta?.environment ?? "…"}</span>
        <div className="ml-auto flex flex-wrap items-center gap-2">
          <a className={linkStyle} href={meta?.apiDocs ?? "/swagger-ui.html"} target="_blank" rel="noreferrer">
            <FileJson className="size-4" aria-hidden /> API
          </a>
          {meta?.lessonUrl && (
            <a className={linkStyle} href={meta.lessonUrl} target="_blank" rel="noreferrer">
              <BookOpen className="size-4" aria-hidden /> Lesson
            </a>
          )}
          <ThemeToggle />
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
