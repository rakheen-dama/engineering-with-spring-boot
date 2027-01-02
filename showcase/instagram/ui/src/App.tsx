import { useCallback, useEffect, useRef, useState, useSyncExternalStore, type ReactNode } from "react";
import { CircleUserRound, ImagePlus, Images, Moon, Sun, UsersRound, GalleryVertical, type LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";
import { Column, focusRing, Link, Notice, Quiet, textLink } from "./app/components";
import { AppProvider, useApp } from "./app/context";
import { keepPerson, keepTheme, keptPerson } from "./app/keep";
import { BehindTheScenes } from "./app/Panel";
import { go, usePath } from "./app/route";
import { Session } from "./app/session";
import { Switcher, Welcome } from "./app/Switcher";
import { UploadsStopped, useStopped } from "./app/Unfinished";
import { screenOf, type Screen } from "./logic/address";
import { Feed } from "./screens/Feed";
import { MyDrafts } from "./screens/MyDrafts";
import { NewPost, NotPostedElsewhere } from "./screens/NewPost";
import { OnePost } from "./screens/OnePost";
import { People } from "./screens/People";
import { Profile } from "./screens/Profile";

/** When somebody else is chosen, every request under way is dropped and everything below is built anew (the key). */
export default function App() {
  const [{ session, visit }, setHere] = useState(() => ({ session: new Session(keptPerson()), visit: 0 }));
  const choose = useCallback((person: string) => {
    session.close();
    keepPerson(person);
    setHere((h) => ({ session: new Session(person), visit: h.visit + 1 }));
    window.scrollTo(0, 0);
  }, [session]);
  useEffect(() => void (visit && document.getElementById("main")?.focus({ preventScroll: true })), [visit]);
  return (
    <AppProvider session={session} key={visit}>
      <Shell choose={choose} />
    </AppProvider>
  );
}

function Shell({ choose }: { choose: (person: string) => void }) {
  const { session, meta } = useApp();
  const { uploads, composing, client } = session;
  const screen = screenOf(usePath());
  const gone = client.person !== null && meta !== null && !meta.people.some((p) => p.id === client.person);
  const known = client.person !== null && !gone && meta?.demo !== false;
  const uploading = useSyncExternalStore(uploads.subscribe, () => uploads.busy);
  const announcing = useSyncExternalStore(composing.subscribe, () => composing.state.busy);
  const sending = uploading || announcing;
  const elsewhere = known && screen.name !== "drafts"; // which shows each of them itself
  const stopped = useStopped(elsewhere);
  const told = elsewhere && stopped > 0 && <UploadsStopped count={stopped} />;
  const overIt = told && screen.name !== "new"; // there it would lie on Post
  useEffect(() => {
    window.addEventListener("online", uploads.online);
    return () => window.removeEventListener("online", uploads.online);
  }, [uploads]);
  useEffect(() => {
    if (!sending) return;
    const warn = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [sending]);
  return (
    <div className={cn("flex min-h-dvh flex-col pb-[calc(var(--bar)+var(--tabs)+var(--drawer)+env(safe-area-inset-bottom)+var(--told,0px))]", overIt && "[--told:3.5rem]")}>
      <a href="#main" className="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:bg-foreground focus:px-4 focus:py-2 focus:text-background">Skip to the screen</a>
      <TopBar screen={screen} person={known ? client.person : null} choose={choose} />
      <Main>
        {meta?.demo === false ? (
          <Column><Notice tone="warn" testId="switcher-off">Choosing who you are is switched off here, and there is no sign-in yet, so Halfstop can't be used. Start it with DEMO_PEOPLE=true.</Notice></Column>
        ) : !known ? <Welcome choose={choose} /> : (
          <>
            {screen.name === "feed" && <Feed />}
            {screen.name === "new" && <>{told && <div className="mx-auto max-w-[680px] px-4 pt-4 min-[720px]:px-0">{told}</div>}<NewPost /></>}
            {screen.name === "drafts" && <MyDrafts />}
            {screen.name === "people" && <People />}
            {screen.name === "profile" && <Profile key={screen.id} id={screen.id} />}
            {screen.name === "post" && <OnePost key={screen.id} id={screen.id} />}
            {screen.name === "nowhere" && <Column><Quiet testId="nowhere">There is no such page. <Link to="/" className={textLink}>Go to your feed</Link></Quiet></Column>}
          </>
        )}
      </Main>
      {known && screen.name !== "new" && (
        <div className="pointer-events-none fixed inset-x-0 bottom-[calc(var(--bar)+var(--tabs)+var(--drawer)+env(safe-area-inset-bottom)+0.5rem)] z-30 mx-auto max-w-[680px] space-y-2 px-4 min-[720px]:px-0">
          <NotPostedElsewhere />
          {told}
        </div>
      )}
      {known && <Tabs screen={screen} person={client.person!} />}
      <BehindTheScenes />
    </div>
  );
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
  return <main id="main" ref={main} tabIndex={-1} className="flex-1 outline-none">{children}</main>;
}

interface Place { to: string; name: string; icon: LucideIcon; here: boolean }
const placesOf = (screen: Screen, person: string): Place[] => [
  { to: "/", name: "Feed", icon: GalleryVertical, here: screen.name === "feed" },
  { to: "/people", name: "People", icon: UsersRound, here: screen.name === "people" || (screen.name === "profile" && screen.id !== person) },
  { to: "/new", name: "New post", icon: ImagePlus, here: screen.name === "new" },
  { to: "/drafts", name: "My drafts", icon: Images, here: screen.name === "drafts" },
  { to: `/people/${person}`, name: "My profile", icon: CircleUserRound, here: screen.name === "profile" && screen.id === person },
];

/** Pressed on the feed it goes to the top, and shows what is new. */
function usePlaceLink() {
  const { feed } = useApp().session;
  return (place: Place) => ({
    to: place.to,
    "aria-current": place.here ? ("page" as const) : undefined,
    onClick: () => {
      if (place.to === "/" && place.here && feed.state.notice) void feed.reload().then(() => window.location.pathname === "/" && go("/"));
    },
  });
}

/** On a phone, where the thumb is. */
function Tabs({ screen, person }: { screen: Screen; person: string }) {
  const link = usePlaceLink();
  return (
    <nav aria-label="Screens" className="fixed inset-x-0 bottom-[calc(var(--bar)+var(--drawer)+env(safe-area-inset-bottom))] z-30 grid h-(--tabs) grid-cols-5 border-t bg-card min-[720px]:hidden">
      {placesOf(screen, person).map((p) => (
        <Link key={p.to} {...link(p)} className={cn("flex flex-col items-center justify-center gap-0.5 text-[0.6875rem] focus-visible:-outline-offset-3", p.here ? "font-semibold text-primary" : "text-muted-foreground")}>
          <p.icon className="size-5" strokeWidth={p.here ? 2.25 : 1.75} aria-hidden /> {p.name}
        </Link>
      ))}
    </nav>
  );
}

function TopBar({ screen, person, choose }: { screen: Screen; person: string | null; choose: (person: string) => void }) {
  const { meta } = useApp();
  const link = usePlaceLink();
  return (
    <header className="sticky top-0 z-30 h-(--top) border-b bg-card">
      <div className="flex h-full items-center gap-4 px-4 min-[720px]:px-6">
        <Link to="/" aria-label="Halfstop, to the feed" className="flex items-center gap-2 rounded-sm font-display text-xl"><Logo /> Halfstop</Link>
        {person && (
          <nav aria-label="Screens" className="hidden h-full items-stretch min-[720px]:flex">
            {placesOf(screen, person).map((p) => (
              <Link key={p.to} {...link(p)} className={cn("relative flex items-center px-3 focus-visible:-outline-offset-3", p.here ? "font-medium after:absolute after:inset-x-3 after:bottom-0 after:h-1 after:bg-primary" : "text-muted-foreground hover:text-foreground")}>{p.name}</Link>
            ))}
          </nav>
        )}
        <div className="ml-auto flex items-center gap-1">
          {meta && <span data-testid="env-badge" className="mr-2 hidden rounded-sm border border-field px-1.5 py-0.5 text-xs text-muted-foreground min-[900px]:inline">{meta.environment}</span>}
          <ThemeToggle />
          {meta?.demo && <Switcher choose={choose} />}
        </div>
      </div>
    </header>
  );
}

/** Half a stop: a disc, one half in the light. */
const Logo = () => <svg viewBox="0 0 24 24" className="size-6" aria-hidden><circle cx="12" cy="12" r="10" fill="none" stroke="currentColor" strokeWidth="2" /><path d="M12 2a10 10 0 0 1 0 20z" fill="currentColor" /></svg>;

function ThemeToggle() {
  const [theme, setTheme] = useState(() => document.documentElement.getAttribute("data-theme") ?? "light");
  const next = theme === "dark" ? "light" : "dark";
  return (
    <button type="button" data-testid="theme-toggle" aria-label={`Switch to the ${next} theme`} className={cn(focusRing, "cursor-pointer rounded-md p-2.5 text-muted-foreground hover:text-foreground")} onClick={() => {
      document.documentElement.setAttribute("data-theme", next);
      keepTheme(next);
      setTheme(next);
    }}>
      {theme === "dark" ? <Sun className="size-5" aria-hidden /> : <Moon className="size-5" aria-hidden />}
    </button>
  );
}
