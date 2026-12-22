import { createContext, useCallback, useContext, useEffect, useId, useMemo, useState, type ReactNode } from "react";
import { visibleName } from "../logic/names";
import type { Client } from "./api";
import { keep, kept } from "./keep";
import { useClient, useLive, type Live } from "./live";
import type { Athlete, Fact, Items, Meta } from "./types";

// What the screens share. All of it belongs to whoever is acting: App builds it anew when somebody else is chosen.

interface AppState {
  client: Client;
  /** Who is chosen. */
  me: string;
  meta: Meta | null;
  people: Live<Items<Athlete>>;
  facts: Fact[];
  show: (source: string, facts: Fact[]) => void;
}

const Ctx = createContext<AppState | null>(null);

export function AppProvider({ children }: { children: ReactNode }) {
  const client = useClient();
  // The last ones this phone heard, so that the page works where there is no signal.
  const askedMeta = useLive<Meta>("/api/meta", (m) => (m ? null : kept("meta") ? 30_000 : 5000));
  const meta = askedMeta.data ?? kept<Meta>("meta");
  const asked = useLive<Items<Athlete>>(meta?.demo === false ? null : "/api/people", (p, error) => (error ? (kept("people") ? 30_000 : 3000) : p?.items.length ? null : 3000));
  useEffect(() => void (askedMeta.data && keep("meta", askedMeta.data)), [askedMeta.data]);
  useEffect(() => void (asked.data?.items.length && keep("people", asked.data)), [asked.data]);
  const people = useMemo(() => ({ ...asked, data: asked.data ?? kept<Items<Athlete>>("people") }), [asked]);

  const [shown, setShown] = useState<Record<string, Fact[]>>({});
  const show = useCallback((source: string, facts: Fact[]) => setShown((all) => ({ ...all, [source]: facts })), []);
  const value = useMemo(() => ({ client, me: client.person ?? "", meta, people, show, facts: Object.values(shown).flat() }), [client, meta, people, show, shown]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useApp(): AppState {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error("useApp outside AppProvider");
  return ctx;
}

/** Shows these facts in the panel for as long as this part of the page is there. */
export function useFacts(facts: Fact[]) {
  const { show } = useApp();
  const source = useId();
  const key = JSON.stringify(facts);
  useEffect(() => show(source, JSON.parse(key) as Fact[]), [key, source, show]);
  useEffect(() => () => show(source, []), [source, show]);
}

export function useTitle(title: string) {
  useEffect(() => {
    document.title = `${title} | Fellmark`;
  }, [title]);
}

const known = new Map<string, Athlete>();
/** Ids that the server left out: nobody has them, or nobody has them yet. Not asked again before then. */
const nobodyUntil = new Map<string, number>();
const NOBODY_MS = 30_000;
export const learn = (...athletes: Athlete[]) => athletes.forEach((a) => known.set(a.athleteId, a));

/** Names for ids: live and the boards know only those. Until a name is here, the id stands in for it. */
export function useNames(ids: string[]): (id: string) => string {
  const { client, people } = useApp();
  people.data?.items.forEach((a) => known.has(a.athleteId) || learn(a));
  const [tries, redraw] = useState(0);
  const missing = [...new Set(ids)].filter((id) => !known.has(id) && (nobodyUntil.get(id) ?? 0) <= performance.now()).sort().slice(0, 100).join(",");
  useEffect(() => {
    if (!missing) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let gone = false;
    const again = () => !gone && redraw((n) => n + 1);
    client.get<Items<Athlete>>(`/api/athletes?ids=${missing}`, { background: true }).then(({ items }) => {
      learn(...items);
      for (const id of missing.split(",")) if (!known.has(id)) nobodyUntil.set(id, performance.now() + NOBODY_MS);
      again();
    }, () => void (timer = setTimeout(again, 5000)));
    return () => {
      gone = true;
      clearTimeout(timer);
    };
  }, [missing, client, tries]);
  return (id) => visibleName(known.get(id) ?? { athleteId: id });
}
