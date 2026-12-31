import { useEffect, useRef, useState, type ReactNode } from "react";
import { BookOpen, Moon, Presentation, Sun } from "lucide-react";
import { cn } from "@/lib/utils";
import { BehindTheScenes } from "./app/BehindTheScenes";
import { focusRing, Link, Notice, Page, Quiet, textLink } from "./app/components";
import { isWeb, MetaContext, useAskedMeta, useMeta } from "./app/meta";
import { useAddress } from "./app/route";
import { BoardScreen, Wall } from "./board/Board";
import { boardAt, screenAt, type Screen } from "./logic/address";
import { Counting } from "./screens/Counting";
import { Desks } from "./screens/Desks";
import { SheetsScreen } from "./screens/Sheets";

export default function App() {
  const meta = useAskedMeta();
  const screen = screenAt(useAddress());
  if (screen.name === "board" && screen.wall)
    return (
      <MetaContext value={meta}>
        <main className="group/wall"><Wall window={screen.window} /></main>
        <BehindTheScenes className="opacity-0 focus-within:opacity-100 hover:opacity-100 has-[[aria-expanded=true]]:opacity-100 in-[:root:has([data-testid=wall][data-awake])]:opacity-100" />
      </MetaContext>
    );
  return (
    <MetaContext value={meta}>
      <div className="flex min-h-dvh flex-col pb-[calc(var(--bar)+var(--drawer))]">
        <a href="#main" className="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:bg-foreground focus:px-4 focus:py-2 focus:text-background">Skip to the screen</a>
        <TopBar screen={screen} />
        <Main name={screen.name}>
          {screen.name === "board" && <BoardScreen window={screen.window} title={screen.title} />}
          {screen.name === "sheets" && <SheetsScreen open={screen.open} />}
          {screen.name === "counting" && <IfOn on={meta?.countingRoom}><Counting /></IfOn>}
          {screen.name === "desks" && <IfOn on={meta?.demo}><Desks /></IfOn>}
          {screen.name === "nowhere" && <Nowhere />}
        </Main>
        <BehindTheScenes />
      </div>
    </MetaContext>
  );
}

const Nowhere = () => <Page><Notice tone="info" testId="nowhere">There is no such page. <Link to="/" className={textLink}>Go to the board</Link></Notice></Page>;

/** A screen that has to be switched on. Until somebody says whether it is, neither the screen nor "no such page". */
function IfOn({ on, children }: { on: boolean | undefined; children: ReactNode }) {
  return on === undefined ? <Page><Quiet className="late">Asking whether this screen is switched on.</Quiet></Page> : on ? children : <Nowhere />;
}

/** A new screen is announced by moving the focus to it, as a new page would. */
function Main({ name, children }: { name: string; children: ReactNode }) {
  const main = useRef<HTMLElement>(null);
  const shown = useRef(name);
  useEffect(() => {
    if (shown.current !== name) main.current?.focus({ preventScroll: true });
    shown.current = name;
  }, [name]);
  return <main id="main" ref={main} tabIndex={-1} className="flex-1 outline-none">{children}</main>;
}

function TopBar({ screen }: { screen: Screen }) {
  const meta = useMeta();
  const at = (name: Screen["name"], to: string, text: string, apart = false) => (
    <Link to={to} aria-current={screen.name === name ? "page" : undefined} data-testid={`nav-${name}`}
      className={cn("flex items-center border-b-3 px-0.5 whitespace-nowrap focus-visible:-outline-offset-3", screen.name === name ? "border-ink font-semibold" : "border-transparent text-muted-foreground hover:text-foreground", apart && "ml-1 sm:ml-4")}>
      {text}
    </Link>
  );
  return (
    <header className="sticky top-0 z-20 border-b bg-card">
      <div className="mx-auto grid h-(--top) max-w-[88rem] grid-cols-[1fr_auto] grid-rows-[3rem_1fr] items-stretch px-4 sm:flex sm:px-8">
        <Link to="/" aria-label="Dueslip, to the board" className="flex items-center sm:mr-8 gap-2.5 font-book text-xl font-semibold"><Logo />Dueslip</Link>
        <nav aria-label="Screens" className="col-span-2 row-start-2 flex gap-5 overflow-x-auto text-[0.9375rem] sm:gap-7 sm:text-base">
          {at("board", "/", "Board")}
          {at("sheets", "/sheets", "Sheets")}
          {meta?.countingRoom && at("counting", "/counting", "Counting room")}
          {meta?.demo && at("desks", "/desks", "The desks", true)}
        </nav>
        <div className="col-start-2 row-start-1 flex w-44 items-center justify-end sm:ml-auto">
          {meta && <span data-testid="env-badge" className="mr-2 rounded-sm border border-input px-1.5 py-0.5 text-xs text-muted-foreground">{meta.environment}</span>}
          {isWeb(meta?.lessonUrl) && <a href={meta.lessonUrl} data-testid="lesson" target="_blank" rel="noreferrer" aria-label="The lesson behind this app" title="The lesson behind this app" className={cn(focusRing, iconButton)}><BookOpen className="size-5" aria-hidden /></a>}
          {screen.name === "board" && <Link to={boardAt({ window: screen.window, wall: true })} data-testid="wall-open" aria-label="Show on a wall screen" title="Show on a wall screen" className={iconButton}><Presentation className="size-5" aria-hidden /></Link>}
          <ThemeToggle />
        </div>
      </div>
    </header>
  );
}

const iconButton = "grid size-10 cursor-pointer place-items-center rounded text-muted-foreground hover:text-foreground";

/** A book with the library's label on its spine. */
const Logo = () => (
  <svg viewBox="0 0 24 24" className="size-7" aria-hidden><path d="M5 2h11v20H5z" fill="#46409f" /><path d="M16 3h3v18h-3z" fill="#fff" stroke="#46409f" /><path d="M5 12.500h11v5H5z" fill="#fff" /><path d="M7.500 15h6" stroke="#46409f" strokeWidth="1.500" /></svg>
);

function ThemeToggle() {
  const [theme, setTheme] = useState(() => document.documentElement.getAttribute("data-theme") ?? "light");
  const next = theme === "dark" ? "light" : "dark";
  return (
    <button type="button" data-testid="theme-toggle" aria-label={`Switch to the ${next} theme`} className={cn(focusRing, iconButton, "-mr-2.5")} onClick={() => {
      document.documentElement.setAttribute("data-theme", next);
      try {
        localStorage.setItem("theme", next);
      } catch {
        // Then only until the next reload.
      }
      setTheme(next);
    }}>
      {theme === "dark" ? <Sun className="size-5" aria-hidden /> : <Moon className="size-5" aria-hidden />}
    </button>
  );
}
