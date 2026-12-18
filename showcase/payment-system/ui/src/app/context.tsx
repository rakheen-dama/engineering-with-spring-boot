import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { ApiError, get, url } from "./api";
import type { Fact, Meta, Page, Session } from "./types";

// What the signed-in screens share: who it is, the app's meta, the screen's facts for the panel, and toasts. Built anew
// for every sign-in (App.tsx gives it a new key).

interface Toast {
  id: number;
  text: string;
  tone: "ok" | "error" | "info";
}

interface AppState {
  meta: Meta | null;
  session: Session;
  facts: Fact[];
  setFacts: (facts: Fact[]) => void;
  toast: (text: string, tone?: Toast["tone"]) => void;
  toasts: Toast[];
}

const Ctx = createContext<AppState | null>(null);

export function AppProvider({ session, meta, children }: { session: Session; meta: Meta | null; children: ReactNode }) {
  const [facts, setFacts] = useState<Fact[]>([]);
  const [toasts, setToasts] = useState<Toast[]>([]);
  const nextToast = useRef(1);

  const toast = useCallback((text: string, tone: Toast["tone"] = "info") => {
    const id = nextToast.current++;
    setToasts((t) => [...t, { id, text, tone }]);
    setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 4500);
  }, []);

  const value = useMemo(() => ({ meta, session, facts, setFacts, toast, toasts }), [meta, session, facts, toast, toasts]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useApp(): AppState {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error("useApp outside AppProvider");
  return ctx;
}

/** Sets this screen's facts for the panel; clears them when the screen goes away. */
export function useFacts(facts: Fact[]) {
  const { setFacts } = useApp();
  const key = JSON.stringify(facts);
  useEffect(() => {
    setFacts(JSON.parse(key) as Fact[]);
  }, [key, setFacts]);
  useEffect(() => () => setFacts([]), [setFacts]);
}

export interface Loaded<T> {
  data: T | null;
  error: unknown;
  /** When the data shown was read. */
  at: number | null;
  reload: (background?: boolean) => Promise<void>;
}

/**
 * Reads a path now, when the page gets the focus again, and after `nextIn(data)` milliseconds: null when nothing is in
 * progress, so a quiet screen asks nothing. After a failure on the server's side it tries again every 5 s. Only the
 * newest answer for the current path counts.
 */
export function useData<T>(path: string | null, nextIn: (data: T) => number | null = () => null): Loaded<T> {
  const [state, setState] = useState<{ path: string | null; data: T | null; error: unknown; at: number | null }>({ path, data: null, error: null, at: null });
  const next = useRef(nextIn);
  next.current = nextIn;
  const load = useRef<(background: boolean) => Promise<void>>(async () => {});

  useEffect(() => {
    if (path === null) return;
    let gone = false;
    let newest = 0;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const read = async (background: boolean) => {
      const mine = ++newest;
      clearTimeout(timer);
      let delay: number | null = null;
      try {
        const data = await get<T>(path, { background });
        if (gone || mine !== newest) return;
        setState({ path, data, error: null, at: Date.now() });
        delay = next.current(data);
      } catch (error) {
        if (gone || mine !== newest || (error instanceof ApiError && error.code === "aborted")) return;
        setState((s) => ({ path, data: s.path === path ? s.data : null, error, at: s.path === path ? s.at : null }));
        if (!(error instanceof ApiError) || error.status === 0 || error.status >= 500) delay = 5000;
      }
      if (delay !== null) timer = setTimeout(() => read(true), delay);
    };
    load.current = read;
    read(false);
    const seen = () => document.visibilityState === "visible" && read(true);
    window.addEventListener("focus", seen);
    document.addEventListener("visibilitychange", seen);
    return () => {
      gone = true;
      load.current = async () => {};
      clearTimeout(timer);
      window.removeEventListener("focus", seen);
      document.removeEventListener("visibilitychange", seen);
    };
  }, [path]);

  const reload = useCallback((background = false) => load.current(background), []);
  const current = state.path === path;
  return { data: current ? state.data : null, error: current ? state.error : null, at: current ? state.at : null, reload };
}

/** Reads again when something starts to be in progress elsewhere, and once more when it is over. */
export function useRestart(list: Loaded<unknown>, busy: boolean) {
  const { reload } = list;
  const before = useRef(busy);
  useEffect(() => {
    if (before.current !== busy) reload(true);
    before.current = busy;
  }, [busy, reload]);
}

export interface Paged<T> extends Loaded<Page<T>> {
  number: number;
  next: (() => void) | null;
  back: (() => void) | null;
}

/** One page of a list at a time, so that a refresh reads exactly what is shown. Another query starts at page one. */
export function usePage<T>(path: string | null, query: Record<string, string | number | null | undefined>, nextIn?: (data: Page<T>) => number | null): Paged<T> {
  const list = path === null ? null : url(path, query);
  const [at, setAt] = useState<{ list: string | null; cursors: string[] }>({ list, cursors: [] });
  if (at.list !== list) setAt({ list, cursors: [] });
  const cursors = at.list === list ? at.cursors : [];
  const loaded = useData<Page<T>>(path === null ? null : url(path, { ...query, cursor: cursors.at(-1) }), nextIn);
  const nextCursor = loaded.data?.nextCursor;
  return {
    ...loaded,
    number: cursors.length + 1,
    next: nextCursor ? () => setAt({ list, cursors: [...cursors, nextCursor] }) : null,
    back: cursors.length ? () => setAt({ list, cursors: cursors.slice(0, -1) }) : null,
  };
}

/** Runs an action once at a time, whatever the number of clicks, and keeps what went wrong. */
export function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const running = useRef(false);
  const run = useCallback(async (action: () => Promise<void>) => {
    if (running.current) return;
    running.current = true;
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(e);
    } finally {
      running.current = false;
      setBusy(false);
    }
  }, []);
  return { busy, error, run, clear: useCallback(() => setError(null), []) };
}
