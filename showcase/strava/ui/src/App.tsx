import { useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { BookOpen, Footprints, List, Moon, Mountain, Sun, Users, type LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";
import { Client } from "./app/api";
import { focusRing, Link, Notice, Quiet, textLink } from "./app/components";
import { AppProvider, useApp } from "./app/context";
import { keepPerson, keptPerson } from "./app/keep";
import { ClientContext } from "./app/live";
import { BehindTheScenes } from "./app/Panel";
import { useRecorder } from "./app/recording";
import { usePath } from "./app/route";
import { useUpdate } from "./app/update";
import { Switcher, Welcome } from "./app/Switcher";
import { routeOf, type Route } from "./logic/address";
import { ActivityScreen } from "./screens/Activity";
import { Boards } from "./screens/Boards";
import { FeedScreen } from "./screens/Feed";
import { Follow } from "./screens/Follow";
import { Friends } from "./screens/Friends";
import { Record } from "./screens/Record";

// When somebody else is chosen, every request under way is dropped and everything below is built anew (the key), so nothing
// of one person reaches the next. The recorder stands outside: a ride goes on, and is saved, as its own athlete's.

export default function App() {
  const [session, setSession] = useState(() => ({ client: new Client(keptPerson()), visit: 0 }));
  const { client } = session;
  const choose = useCallback((id: string) => {
    client.close();
    keepPerson(id);
    setSession((s) => ({ client: new Client(id), visit: s.visit + 1 }));
  }, [client]);
  return (
    <ClientContext.Provider value={client} key={session.visit}>
      <AppProvider>
        <Shell choose={choose} />
      </AppProvider>
    </ClientContext.Provider>
  );
}

function Shell({ choose }: { choose: (id: string) => void }) {
  const { client, meta, people } = useApp();
  const { recording } = useRecorder();
  const route = routeOf(usePath());
  const nobody = client.person === null;
  const gone = !nobody && !!people.data?.items.length && !people.data.items.some((p) => p.athleteId === client.person);
  // A ride goes on whoever is here: its screen is never taken away.
  const riding = recording !== null && route.screen === "record";
  return (
    <div className="min-h-screen pb-[calc(var(--bar)+2rem)]">
      <a href="#main" className="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:bg-foreground focus:px-4 focus:py-2 focus:text-background">Skip to the screen</a>
      <TopBar route={route} choose={choose} />
      <Main>
        {riding ? <Screen route={route} /> : meta?.demo === false ? (
          <Notice tone="warn" testId="switcher-off">Choosing who you are is switched off here, and there is no sign-in yet, so Fellmark can't be used. Start it with ./run.sh up, or set DEMO=true.</Notice>
        ) : nobody || gone ? <Welcome people={people} choose={choose} lost={gone} /> : <Screen route={route} />}
      </Main>
      <BehindTheScenes />
    </div>
  );
}

function Screen({ route }: { route: Route }) {
  switch (route.screen) {
    case "record": return <Record />;
    case "feed": return <FeedScreen />;
    case "boards": return <Boards />;
    case "friends": return <Friends />;
    case "follow": return <Follow key={route.athleteId} athleteId={route.athleteId} />;
    case "activity": return <ActivityScreen key={route.athleteId + route.activityId} {...route} />;
    default: return <Quiet testId="nowhere">There is no such page. <Link to="/feed" className={textLink}>Go to the feed</Link></Quiet>;
  }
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
  return <main id="main" ref={main} tabIndex={-1} className="mx-auto max-w-5xl px-4 py-4 outline-none sm:px-6 sm:py-8">{children}</main>;
}

const SCREENS: { to: string; name: string; here: Route["screen"][]; icon: LucideIcon }[] = [
  { to: "/", name: "Record", here: ["record"], icon: Footprints },
  { to: "/feed", name: "Feed", here: ["feed", "follow", "activity"], icon: List },
  { to: "/boards", name: "Boards", here: ["boards"], icon: Mountain },
  { to: "/friends", name: "Friends", here: ["friends"], icon: Users },
];

function TopBar({ route, choose }: { route: Route; choose: (id: string) => void }) {
  const { client, meta, people } = useApp();
  const { recording } = useRecorder();
  const update = useUpdate();
  return (
    <header className="border-b bg-card">
      <div className="mx-auto flex h-14 max-w-5xl items-center gap-x-3 px-4 sm:px-6">
        <Link to="/" aria-label="Fellmark, to the recorder" className="flex items-center gap-2 text-lg font-bold tracking-tight"><Logo /> Fellmark</Link>
        {client.person !== null && (
          <nav aria-label="Screens" className="fixed bottom-0 left-0 z-40 flex h-(--bar) w-4/5 border-t bg-card md:static md:ml-4 md:h-full md:w-auto md:border-0">
            {SCREENS.map(({ to, name, here, icon: Icon }) => {
              const current = here.includes(route.screen);
              const out = to === "/" && recording !== null;
              return (
                <Link key={to} to={to} aria-current={current ? "page" : undefined} aria-label={out ? "Record: out now" : undefined}
                  className={cn("relative flex flex-1 flex-col items-center justify-center gap-1 text-xs focus-visible:-outline-offset-3 md:flex-none md:flex-row md:px-4 md:text-sm", current ? "font-semibold text-foreground before:absolute before:inset-x-3 before:top-0 before:h-1 before:bg-foreground md:before:top-auto md:before:bottom-0" : "text-muted-foreground hover:text-foreground")}>
                  <Icon className="size-5 md:hidden" aria-hidden />
                  <span className="flex items-center gap-1.5">{name}{out && <span aria-hidden className="size-2 rounded-full bg-error" />}</span>
                </Link>
              );
            })}
          </nav>
        )}
        <div className="ml-auto flex min-w-0 items-center gap-1">
          {meta && <span data-testid="env-badge" className="hidden rounded border px-1.5 py-0.5 text-xs text-muted-foreground min-[420px]:inline">{meta.environment}</span>}
          {meta && /^https?:/.test(meta.lessonUrl) && <a href={meta.lessonUrl} data-testid="lesson" target="_blank" rel="noreferrer" aria-label="The lesson behind this app" title="The lesson behind this app" className={cn("rounded-full p-2 text-muted-foreground hover:text-foreground", focusRing)}><BookOpen className="size-4" aria-hidden /></a>}
          <ThemeToggle />
          {client.person !== null && meta?.demo !== false && <Switcher people={people.data?.items ?? []} me={client.person} choose={choose} />}
        </div>
      </div>
      {update && !recording && (
        <div className="border-t"><p role="status" data-testid="update" className="mx-auto max-w-5xl px-4 py-2 text-sm sm:px-6">There is a newer Fellmark on this phone. <button type="button" onClick={() => location.reload()} className={cn(textLink, focusRing, "cursor-pointer")}>Open it</button></p></div>
      )}
    </header>
  );
}

/** A fell, with a route painted over it. */
const Logo = () => (
  <svg viewBox="0 0 24 24" className="size-6" aria-hidden><path fill="none" stroke="var(--accent)" strokeWidth="3" strokeLinecap="round" strokeLinejoin="round" d="M2 19 8 8l4 6 4-9 6 14" /></svg>
);

function ThemeToggle() {
  const [theme, setTheme] = useState(() => document.documentElement.getAttribute("data-theme") ?? "light");
  const next = theme === "dark" ? "light" : "dark";
  return (
    <button type="button" data-testid="theme-toggle" aria-label={`Switch to the ${next} theme`} className={cn("cursor-pointer rounded-full p-2 text-muted-foreground hover:text-foreground", focusRing)} onClick={() => {
      document.documentElement.setAttribute("data-theme", next);
      try {
        localStorage.setItem("theme", next);
      } catch {
        // Then only until the next reload.
      }
      setTheme(next);
    }}>
      {theme === "dark" ? <Sun className="size-4" aria-hidden /> : <Moon className="size-4" aria-hidden />}
    </button>
  );
}
