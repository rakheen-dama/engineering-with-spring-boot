import { createContext, useCallback, useContext, useEffect, useId, useMemo, useState, type ReactNode } from "react";
import { useLive, useClient, type Live } from "./live";
import type { Client } from "./api";
import type { Fact, Meta, Page, Person } from "./types";
import { useUploads, type Uploading } from "./uploading";

// What the screens share. All of it belongs to whoever is acting: App builds it anew when somebody else sits down.

interface AppState {
  client: Client;
  meta: Meta | null;
  people: Live<Page<Person>>;
  /** Null: nobody chosen, or the list isn't here yet (then `client.person` still has the id). */
  person: Person | null;
  facts: Fact[];
  /** A run in Temporal to link to from the panel. */
  run: string | null;
  show: (source: string, facts: Fact[], run: string | null) => void;
  uploading: Uploading;
}

const Ctx = createContext<AppState | null>(null);

// The same for everybody, so whoever comes next needn't wait for them.
let knownMeta: Meta | null = null;
let knownPeople: Page<Person> | null = null;

export function AppProvider({ children }: { children: ReactNode }) {
  const client = useClient();
  const askedMeta = useLive<Meta>(knownMeta ? null : "/api/meta", (m) => (m ? null : 5000));
  const meta = (knownMeta ??= askedMeta.data);
  const asked = useLive<Page<Person>>(knownPeople || meta?.people === false ? null : "/api/people", (p) => (p ? null : 3000));
  knownPeople ??= asked.data;
  const people = useMemo(() => ({ ...asked, data: knownPeople }), [asked]);
  const person = people.data?.items.find((p) => p.id === client.person) ?? null;

  const [shown, setShown] = useState<Record<string, { facts: Fact[]; run: string | null }>>({});
  const show = useCallback((source: string, facts: Fact[], run: string | null) => setShown((all) => ({ ...all, [source]: { facts, run } })), []);
  const uploading = useUploads(client);
  const value = useMemo(() => {
    const all = Object.values(shown);
    return { client, person, meta, people, show, uploading, facts: all.flatMap((s) => s.facts), run: all.find((s) => s.run)?.run ?? null };
  }, [client, person, meta, people, show, uploading, shown]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useApp(): AppState {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error("useApp outside AppProvider");
  return ctx;
}

/** Shows these facts in the panel for as long as this part of the page is there. */
export function useFacts(facts: Fact[], run: string | null = null) {
  const { show } = useApp();
  const source = useId();
  const key = JSON.stringify(facts);
  useEffect(() => show(source, JSON.parse(key) as Fact[], run), [key, run, source, show]);
  useEffect(() => () => show(source, [], null), [source, show]);
}

export function useTitle(title: string) {
  useEffect(() => {
    document.title = `${title} | Benchreel`;
  }, [title]);
}
