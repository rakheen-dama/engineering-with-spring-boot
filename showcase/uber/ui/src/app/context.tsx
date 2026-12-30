import { createContext, useCallback, useContext, useEffect, useId, useMemo, useState, type ReactNode } from "react";
import type { Client } from "./api";
import { keep, kept } from "./keep";
import { useClient, useLive, type Live } from "./live";
import type { Fact, Meta, Person } from "./types";

// What the screens share. All of it belongs to whoever is acting: App builds it anew when somebody else is chosen.

/** A fact, perhaps with where to see it. */
export interface Shown extends Fact { href?: string; link?: string }

interface AppState {
  client: Client;
  /** Who is chosen, if we know them. */
  me: Person | null;
  meta: Meta | null;
  people: Live<{ items: Person[] }>;
  facts: Shown[];
  show: (source: string, facts: Shown[]) => void;
}

const Ctx = createContext<AppState | null>(null);

export function AppProvider({ children }: { children: ReactNode }) {
  const client = useClient();
  // The last ones this browser heard: the city is a stand-in, and rides go on without it.
  const askedMeta = useLive<Meta>("/api/meta", (m) => (m ? null : 3000));
  const meta = askedMeta.data ?? kept<Meta>("meta");
  const asked = useLive<{ items: Person[] }>(meta?.demo === false ? null : "/api/city/people", (p, error) => (error || !p?.items.length ? 3000 : null));
  useEffect(() => void (askedMeta.data && keep("meta", askedMeta.data)), [askedMeta.data]);
  useEffect(() => void (asked.data?.items.length && keep("people", asked.data)), [asked.data]);
  const people = useMemo(() => ({ ...asked, data: asked.data ?? kept<{ items: Person[] }>("people") }), [asked]);
  const me = people.data?.items.find((p) => p.id === client.person) ?? null;

  const [shown, setShown] = useState<Record<string, Shown[]>>({});
  const show = useCallback((source: string, facts: Shown[]) => setShown((all) => ({ ...all, [source]: facts })), []);
  const value = useMemo(() => ({ client, me, meta, people, show, facts: Object.values(shown).flat() }), [client, me, meta, people, show, shown]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useApp(): AppState {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error("useApp outside AppProvider");
  return ctx;
}

/** Shows these facts in the panel for as long as this part of the page is there. */
export function useFacts(facts: Shown[]) {
  const { show } = useApp();
  const source = useId();
  const key = JSON.stringify(facts);
  useEffect(() => show(source, JSON.parse(key) as Shown[]), [key, source, show]);
  useEffect(() => () => show(source, []), [source, show]);
}

export const isWeb = (url: string | undefined): url is string => /^https?:/.test(url ?? "");

/** The search of a ride, in Temporal. */
export function useSearchLink() {
  const { meta } = useApp();
  return (rideId: string) => (isWeb(meta?.temporalUrl) ? `${meta.temporalUrl}/namespaces/kerbline/workflows/ride-${rideId}` : undefined);
}

export function useTitle(title: string) {
  useEffect(() => {
    document.title = `${title} | Kerbline`;
  }, [title]);
}
