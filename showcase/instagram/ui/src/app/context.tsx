import { createContext, useCallback, useContext, useEffect, useId, useMemo, useState, useSyncExternalStore, type ReactNode } from "react";
import { madeAt } from "../logic/format";
import { keep, kept } from "./keep";
import { AGAIN_MS, useAsked } from "./live";
import type { Session } from "./session";
import type { Copies, Fact, Meta } from "./types";

/** A fact, perhaps with where to see it. */
export interface Shown extends Fact { href?: string }

interface AppState {
  session: Session;
  meta: Meta | null;
  /** Nobody has told us yet what this is, and somebody was asked. */
  metaError: unknown;
  nameOf: (id: string) => string;
  facts: Shown[];
  show: (source: string, facts: Shown[]) => void;
}

const Ctx = createContext<AppState | null>(null);

export function AppProvider({ session, children }: { session: Session; children: ReactNode }) {
  const asked = useAsked<Meta>((again) => session.client.get("/api/meta", again), (m) => (m ? null : AGAIN_MS), "meta");
  const meta = useMemo(() => asked.data ?? kept<Meta>("meta"), [asked.data]);
  useEffect(() => void (asked.data && keep("meta", asked.data)), [asked.data]);
  const people = useSyncExternalStore(session.circle.subscribe, () => session.circle.version);
  // People's names come from follow-service; while it is away from the gateway, which knows whom one can be, or it is the id.
  const nameOf = useCallback((id: string) => session.circle.person(id)?.name ?? meta?.people.find((p) => p.id === id)?.name ?? id, [session, meta, people]); // eslint-disable-line react-hooks/exhaustive-deps

  const [shown, setShown] = useState<Record<string, Shown[]>>({});
  const show = useCallback((source: string, facts: Shown[]) => setShown((all) => ({ ...all, [source]: facts })), []);
  const value = useMemo(() => ({ session, meta, metaError: asked.error, nameOf, show, facts: Object.values(shown).flat() }), [session, meta, asked.error, nameOf, show, shown]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useApp(): AppState {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error("useApp outside AppProvider");
  return ctx;
}

/** Shows these facts in "Behind the scenes" for as long as this part of the page is there. */
export function useFacts(facts: Shown[]) {
  const { show } = useApp();
  const source = useId();
  const key = JSON.stringify(facts);
  useEffect(() => show(source, JSON.parse(key) as Shown[]), [key, source, show]);
  useEffect(() => () => show(source, []), [source, show]);
}

/** For so long after a post was made it may still be on its way into feeds. */
const FAN_OUT_MS = 10 * 60_000;

/** How many feeds a post was copied to, once a worker got to it. */
export function useCopies(postId: string | null) {
  const { session } = useApp();
  const { data } = useAsked<Copies>((again) => session.client.get(`/api/posts/${postId}/copies`, again), (c) => (c?.parts || !postId || Date.now() - madeAt(postId) > FAN_OUT_MS ? null : AGAIN_MS), postId);
  useFacts(data?.facts ?? []);
}

export const isWeb = (url: string | undefined): url is string => /^https?:/.test(url ?? "");

export function useTitle(title: string) {
  useEffect(() => {
    document.title = `${title} | Halfstop`;
  }, [title]);
}
