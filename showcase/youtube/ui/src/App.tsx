import { useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { BookOpen, Moon, Sun } from "lucide-react";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { Client } from "./app/api";
import { Failure, focusRing, Link, Notice, Quiet, textLink } from "./app/components";
import { AppProvider, useApp } from "./app/context";
import { keep, read } from "./app/keep";
import { ClientContext } from "./app/live";
import { BehindTheScenes } from "./app/Panel";
import { go, routeOf, usePath, type Route } from "./app/route";
import { Switcher, Welcome } from "./app/Switcher";
import type { Person } from "./app/types";
import { Bench } from "./screens/Bench";
import { OwnClip } from "./screens/OwnClip";
import { Shelf } from "./screens/Shelf";
import { Upload } from "./screens/Upload";
import { Watch } from "./screens/Watch";

// Who sits here is kept for the tab, so two tabs can be two people. When it changes, every request under way is dropped
// and everything below is built anew (the key), so nothing of one person reaches the next.

const KEPT = "benchreel-person";

export default function App() {
  const [session, setSession] = useState(() => ({ client: new Client(read(KEPT)), visit: 0, lost: false }));
  const become = useCallback((id: string | null, lost = false) => {
    keep(KEPT, id);
    setSession((s) => ({ client: new Client(id), visit: s.visit + 1, lost }));
  }, []);
  const { client } = session;
  useEffect(() => {
    client.onNobody = () => become(null, true);
    return () => {
      client.onNobody = () => {};
    };
  }, [client, become]);
  return (
    <ClientContext.Provider value={client} key={session.visit}>
      <AppProvider>
        <Shell become={become} lost={session.lost} />
      </AppProvider>
    </ClientContext.Provider>
  );
}

function Shell({ become, lost }: { become: (id: string | null, lost?: boolean) => void; lost: boolean }) {
  const { client, meta, people, person, uploading } = useApp();
  const route = routeOf(usePath());

  const choose = (p: Person) => {
    if (uploading.busy && !window.confirm("An upload is on its way. It stops when you switch, and can be gone on with later. Switch?")) return;
    // Somebody else's bench is no place to begin.
    if (client.person !== null && (route.screen === "own" || (p.role !== "maker" && (route.screen === "upload" || route.screen === "bench")))) go("/", true);
    client.close();
    become(p.id);
  };
  // With an id but no name yet: the list is on its way, or can't be had, and the id alone is enough for every question.
  const gone = client.person !== null && people.data !== null && !person;

  return (
    <div className="min-h-screen pb-20">
      <TopBar route={route} choose={choose} />
      <Main>
        {meta?.people === false ? (
          <Notice tone="warn" testId="switcher-off">Choosing a person is switched off here, and Benchreel shows nothing to nobody. Start it with ./run.sh up, or set DEMO_PEOPLE=true.</Notice>
        ) : client.person === null || gone ? (
          <Welcome people={people} choose={choose} lost={lost || gone} />
        ) : (
          <Screen route={route} person={person} />
        )}
      </Main>
      <BehindTheScenes />
    </div>
  );
}

function Screen({ route, person }: { route: Route; person: Person | null }) {
  if (route.screen === "nowhere") return <Quiet testId="nowhere">There is no such page. <Link to="/" className={textLink}>Go to the shelf</Link></Quiet>;
  if (route.screen === "shelf") return <Shelf />;
  if (route.screen === "watch") return <Watch key={route.id} id={route.id} />;
  if (person?.role === "learner") return <Quiet testId="makers-only">Only makers have a bench here. Switch to Mara or Tomas at the top, or <Link to="/" className={textLink}>go to the shelf</Link>.</Quiet>;
  if (route.screen === "own") return <OwnClip key={route.id} id={route.id} />;
  return route.screen === "bench" ? <Bench /> : <Upload />;
}

/** A new screen is announced by moving the focus to it, as a new page would. */
function Main({ children }: { children: ReactNode }) {
  const main = useRef<HTMLElement>(null);
  const path = usePath();
  const shown = useRef(path);
  useEffect(() => {
    if (shown.current !== path) main.current?.focus({ preventScroll: true });
    shown.current = path;
  }, [path]);
  return <main ref={main} tabIndex={-1} className="mx-auto max-w-6xl px-4 py-6 outline-none sm:px-6 sm:py-10">{children}</main>;
}

function TopBar({ route, choose }: { route: Route; choose: (p: Person) => void }) {
  const { client, meta, people, person, uploading } = useApp();
  const maker = person?.role === "maker";
  const screens = client.person === null ? [] : [["/", "Shelf", ["shelf", "watch"]] as const, ...(maker ? [["/upload", "Upload", ["upload"]] as const, ["/bench", "My bench", ["bench", "own"]] as const] : [])];
  const { job } = uploading;
  return (
    <header className="border-b bg-card">
      <div className={cn("mx-auto flex max-w-6xl flex-wrap items-center gap-x-4 px-4 pt-3 sm:flex-nowrap sm:px-6 sm:py-0", screens.length === 0 && "pb-3")}>
        <Link to="/" aria-label="Benchreel, to the start" className="flex items-center gap-2 text-lg font-semibold tracking-tight sm:py-3"><Mark /> Benchreel</Link>
        <nav aria-label="Screens" className="order-last flex w-full self-stretch sm:order-none sm:w-auto">
          {screens.map(([to, name, here]) => {
            const current = (here as readonly string[]).includes(route.screen);
            return (
              <Link key={to} to={to} aria-current={current ? "page" : undefined} className={cn("relative flex items-center border-b-3 px-3 py-2 text-sm first:pl-0 sm:first:pl-3", current ? "border-foreground font-medium" : "border-transparent text-muted-foreground hover:text-foreground")}>
                {name}
                {to === "/upload" && uploading.busy && job && <span aria-hidden className="absolute inset-x-3 bottom-1 h-0.5 bg-muted"><span className="block h-full bg-primary" style={{ width: `${(100 * job.sentBytes) / job.sizeBytes}%` }} /></span>}
              </Link>
            );
          })}
        </nav>
        <div className="ml-auto flex items-center gap-2">
          {meta && <span data-testid="env-badge" className="rounded-full border px-2 py-0.5 text-xs">{meta.environment}</span>}
          {meta?.lessonUrl && <a href={meta.lessonUrl} data-testid="lesson" target="_blank" rel="noreferrer" aria-label="The lesson behind this app" title="The lesson behind this app" className={cn("rounded-md p-1.5 text-muted-foreground hover:text-foreground", focusRing)}><BookOpen className="size-4" aria-hidden /></a>}
          <ThemeToggle />
          {meta?.people !== false && <Switcher people={people.data?.items ?? []} person={person} choose={choose} />}
        </div>
      </div>
      {people.error && client.person !== null && !person ? <div className="mx-auto max-w-6xl px-4 pb-3 sm:px-6"><Failure error={people.error} testId="unreachable" /></div> : null}
    </header>
  );
}

/** A bench with a strip of film as its ruler. */
const Mark = () => (
  <svg viewBox="0 0 24 24" className="size-6 text-primary" aria-hidden>
    <path fill="currentColor" d="M1 13h22v3H1zM4 16h2.5v6H4zM17.5 16H20v6h-2.5zM9 3l7 4-7 4z" />
  </svg>
);

function ThemeToggle() {
  const [theme, setTheme] = useState(() => document.documentElement.getAttribute("data-theme") ?? "light");
  const next = theme === "dark" ? "light" : "dark";
  return (
    <Button size="icon" variant="ghost" data-testid="theme-toggle" aria-label={`Switch to the ${next} theme`} onClick={() => {
      document.documentElement.setAttribute("data-theme", next);
      try {
        localStorage.setItem("theme", next);
      } catch {
        // Then only until the next reload.
      }
      setTheme(next);
    }}>
      {theme === "dark" ? <Sun /> : <Moon />}
    </Button>
  );
}
