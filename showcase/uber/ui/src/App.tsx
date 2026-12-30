import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { BookOpen, Moon, Sun } from "lucide-react";
import { cn } from "@/lib/utils";
import { Client } from "./app/api";
import { focusRing, Link, Notice, Quiet, textLink } from "./app/components";
import { AppProvider, isWeb, useApp } from "./app/context";
import { keepPerson, keptPerson } from "./app/keep";
import { ClientContext } from "./app/live";
import { BehindTheScenes } from "./app/Panel";
import { leavePhone, phoneOf } from "./app/phones";
import { go, usePath } from "./app/route";
import { Switcher, Welcome } from "./app/Switcher";
import type { Person, Role } from "./app/types";
import { screenOf, type Screen } from "./logic/address";
import { Dispatch } from "./screens/Dispatch";
import { Drive, NotADriver } from "./screens/Drive";
import { RideScreen } from "./screens/Ride";
import { Trips } from "./screens/Trips";

// When somebody else is chosen, every request under way is dropped and everything below is built anew (the key), so nothing
// of one person reaches the next. A driver goes off duty first.

const PATHS: Record<Exclude<Screen, "nowhere">, string> = { ride: "/", trips: "/trips", drive: "/drive", dispatch: "/dispatch" };
const NAMES = { ride: "Ride", trips: "Trips", drive: "Drive", dispatch: "Dispatch" };
/** The first one is where they begin. */
const SCREENS: Record<Role, (keyof typeof PATHS)[]> = { RIDER: ["ride", "trips"], DRIVER: ["drive", "trips"], DISPATCHER: ["dispatch", "ride", "trips"] };

export default function App() {
  const [session, setSession] = useState(() => ({ client: new Client(keptPerson()), visit: 0 }));
  const { client } = session;
  const choose = useCallback((person: Person) => {
    if (client.person) leavePhone(client.person);
    client.close();
    keepPerson(person.id);
    const mine = SCREENS[person.role];
    const here = screenOf(window.location.pathname);
    // "/" is where everybody comes in: it isn't a choice of screen.
    if (here === "ride" || !mine.some((s) => s === here)) go(PATHS[mine[0]]);
    setSession((s) => ({ client: new Client(person.id), visit: s.visit + 1 }));
  }, [client]);
  return (
    <ClientContext.Provider value={client} key={session.visit}>
      <AppProvider>
        <Shell choose={choose} />
      </AppProvider>
    </ClientContext.Provider>
  );
}

function Shell({ choose }: { choose: (person: Person) => void }) {
  const { client, me, meta, people } = useApp();
  const screen = screenOf(usePath());
  // On duty wherever the driver looks: the phone isn't a part of the screen.
  const line = useMemo(() => (me?.role === "DRIVER" && meta?.demo !== false ? phoneOf(me.id) : null), [me?.role, me?.id, meta?.demo]);
  const gone = client.person !== null && !!people.data?.items.length && !me;
  return (
    <div className="flex min-h-dvh flex-col pb-[calc(var(--bar)+var(--drawer))]">
      <a href="#main" className="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:bg-foreground focus:px-4 focus:py-2 focus:text-background">Skip to the screen</a>
      <TopBar screen={screen} choose={choose} />
      <Main>
        {meta?.demo === false ? (
          <div className="mx-auto max-w-3xl px-4 py-8"><Notice tone="warn" testId="switcher-off">Choosing who you are is switched off here, and there is no sign-in yet, so Kerbline can't be used. Start it with ./run.sh up, or set DEMO=true.</Notice></div>
        ) : client.person === null || gone ? <Welcome choose={choose} lost={gone} /> : !me ? <Quiet className="late px-4">Seeing who is here.</Quiet> : (
          <>
            {screen === "ride" && (me.role === "DRIVER" ? <Elsewhere testId="riders-only">{me.name} drives, and nobody can do both. Choose a rider at the top to ask for a ride, or go to <Link to="/drive" className={textLink}>Drive</Link>.</Elsewhere> : <RideScreen />)}
            {screen === "trips" && <Trips />}
            {screen === "drive" && (line ? <Drive key={me.id} me={me} line={line} /> : <NotADriver name={me.name} />)}
            {screen === "dispatch" && (me.role === "DISPATCHER" ? <Dispatch /> : <Elsewhere testId="dispatchers-only">Only the dispatcher can see this. Choose Gwen at the top to watch the searches.</Elsewhere>)}
            {screen === "nowhere" && <Elsewhere testId="nowhere">There is no such page. <Link to={PATHS[SCREENS[me.role][0]]} className={textLink}>Go to {NAMES[SCREENS[me.role][0]]}</Link></Elsewhere>}
          </>
        )}
      </Main>
      <BehindTheScenes />
    </div>
  );
}

const Elsewhere = ({ testId, children }: { testId: string; children: ReactNode }) => <Quiet testId={testId} className="mx-auto max-w-3xl px-4 py-10 text-lg">{children}</Quiet>;

/** A new screen is announced by moving the focus to it, as a new page would. */
function Main({ children }: { children: ReactNode }) {
  const main = useRef<HTMLElement>(null);
  const path = usePath();
  const shown = useRef(path);
  useEffect(() => {
    if (shown.current !== path) main.current?.focus({ preventScroll: true });
    shown.current = path;
  }, [path]);
  return <main id="main" ref={main} tabIndex={-1} className="flex-1 outline-none">{children}</main>;
}

function TopBar({ screen, choose }: { screen: Screen; choose: (person: Person) => void }) {
  const { client, me, meta } = useApp();
  return (
    <header className="sticky top-0 z-30 border-b border-border bg-card">
      <div className="flex h-14 items-center gap-x-1 px-3 sm:px-6">
        <Link to={me ? PATHS[SCREENS[me.role][0]] : "/"} aria-label="Kerbline, to the first screen" className="flex items-center gap-2 rounded pr-2 font-sign text-xl"><Logo /><span className={cn(me && "max-[430px]:sr-only")}>Kerbline</span></Link>
        {me && (
          <nav aria-label="Screens" className="flex h-full">
            {SCREENS[me.role].map((s) => (
              <Link key={s} to={PATHS[s]} aria-current={screen === s ? "page" : undefined}
                className={cn("relative flex items-center px-2.5 focus-visible:-outline-offset-3 sm:px-4", screen === s ? "font-semibold after:absolute after:inset-x-1.5 after:bottom-0 after:h-1.5 after:bg-paint" : "text-muted-foreground hover:text-foreground")}>
                {NAMES[s]}
              </Link>
            ))}
          </nav>
        )}
        <div className="ml-auto flex min-w-0 items-center">
          {meta && <span data-testid="env-badge" className="mr-1 hidden rounded-sm border border-input px-1.5 py-0.5 text-xs text-muted-foreground sm:inline">{meta.environment}</span>}
          {isWeb(meta?.lessonUrl) && <a href={meta.lessonUrl} data-testid="lesson" target="_blank" rel="noreferrer" aria-label="The lesson behind this app" title="The lesson behind this app" className={cn(focusRing, "hidden rounded p-2.5 text-muted-foreground hover:text-foreground sm:block")}><BookOpen className="size-5" aria-hidden /></a>}
          <ThemeToggle />
          {client.person !== null && meta?.demo !== false && <Switcher choose={choose} />}
        </div>
      </div>
    </header>
  );
}

/** A kerb: two painted stones and a bare one, seen from the road. */
const Logo = () => (
  <svg viewBox="0 0 24 24" className="size-7" aria-hidden><rect x="1" y="8" width="7" height="11" rx="1" fill="var(--paint)" /><rect x="8.500" y="8" width="7" height="11" rx="1" fill="#98a4aa" /><rect x="16" y="8" width="7" height="11" rx="1" fill="var(--paint)" /><path d="M1 16h7v2a1 1 0 0 1-1 1H2a1 1 0 0 1-1-1zM16 16h7v2a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1z" fill="var(--paint-front)" /></svg>
);

function ThemeToggle() {
  const [theme, setTheme] = useState(() => document.documentElement.getAttribute("data-theme") ?? "light");
  const next = theme === "dark" ? "light" : "dark";
  return (
    <button type="button" data-testid="theme-toggle" aria-label={`Switch to the ${next} theme`} className={cn(focusRing, "cursor-pointer rounded p-2.5 text-muted-foreground hover:text-foreground")} onClick={() => {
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
