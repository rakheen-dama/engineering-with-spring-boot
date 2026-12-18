import { createContext, useCallback, useContext, useEffect, useId, useMemo, useRef, useState, type ReactNode } from "react";
import { ApiError, get, url } from "./api";
import { useAttempt, type Attempt } from "./attempt";
import type { Acting } from "./session";
import type { CashOut, Fact, FundingRequest, Meta, Page, TopUp, TransferAnswer, TransferRequest } from "./types";

// What the screens share. All of it belongs to whoever is acting: App.tsx builds it anew for every choice in the account
// switcher.

interface Toast {
  id: number;
  text: string;
}

interface AppState {
  meta: Meta | null;
  acting: Acting | null;
  facts: Fact[];
  setFacts: (source: string, facts: Fact[]) => void;
  toast: (text: string) => void;
  toasts: Toast[];
  /** Goes up when something changed: every list on the page is read again. */
  version: number;
  changed: () => void;
  /** Whether something was done moments ago, so that its consequences (an event, a notification) are on their way. */
  settling: () => boolean;
  payment: Attempt<TransferRequest, TransferAnswer>;
  topUp: Attempt<FundingRequest, TopUp>;
  cashOut: Attempt<FundingRequest, CashOut>;
}

const Ctx = createContext<AppState | null>(null);
const SETTLES_MS = 12_000;

export function AppProvider({ acting, meta, children }: { acting: Acting | null; meta: Meta | null; children: ReactNode }) {
  const [factsBy, setFactsBy] = useState<Record<string, Fact[]>>({});
  const [toasts, setToasts] = useState<Toast[]>([]);
  const [version, setVersion] = useState(0);
  const nextToast = useRef(1);
  const changedAt = useRef(0);

  const setFacts = useCallback((source: string, facts: Fact[]) => setFactsBy((all) => ({ ...all, [source]: facts })), []);
  const toast = useCallback((text: string) => {
    const id = nextToast.current++;
    setToasts((t) => [...t, { id, text }]);
    setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 4500);
  }, []);
  const changed = useCallback(() => {
    changedAt.current = Date.now();
    setVersion((v) => v + 1);
  }, []);
  const settling = useCallback(() => Date.now() - changedAt.current < SETTLES_MS, []);

  const payment = useAttempt<TransferRequest, TransferAnswer>("/api/transfers", changed);
  const topUp = useAttempt<FundingRequest, TopUp>("/api/top-ups", changed);
  const cashOut = useAttempt<FundingRequest, CashOut>("/api/cash-outs", changed);

  const facts = useMemo(() => Object.values(factsBy).flat(), [factsBy]);
  const value = useMemo(
    () => ({ meta, acting, facts, setFacts, toast, toasts, version, changed, settling, payment, topUp, cashOut }),
    [meta, acting, facts, setFacts, toast, toasts, version, changed, settling, payment, topUp, cashOut],
  );
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useApp(): AppState {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error("useApp outside AppProvider");
  return ctx;
}

/** Shows these facts in the panel for as long as this part of the page is there. */
export function useFacts(facts: Fact[]) {
  const { setFacts } = useApp();
  const source = useId();
  const key = JSON.stringify(facts);
  useEffect(() => setFacts(source, JSON.parse(key) as Fact[]), [key, source, setFacts]);
  useEffect(() => () => setFacts(source, []), [source, setFacts]);
}

export interface Loaded<T> {
  data: T | null;
  error: unknown;
  /** When the data shown was read. */
  at: number | null;
  reload: (background?: boolean) => Promise<void>;
}

interface Reading {
  /** Failures aren't put into the request log. */
  quiet?: boolean;
  /** Not read again when something changed or the page gets the focus. */
  alone?: boolean;
}

/**
 * Reads a path now, when something changed, when the page gets the focus again, and after `nextIn(data)` milliseconds:
 * null when nothing is in progress, so a quiet screen asks nothing. After a failure on the server's side it tries again
 * every 5 s. Only the newest answer for the current path counts.
 */
export function useData<T>(path: string | null, nextIn: (data: T) => number | null = () => null, { quiet = false, alone = false }: Reading = {}): Loaded<T> {
  const { version, settling } = useApp();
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
        const data = await get<T>(path, { background, quiet });
        if (gone || mine !== newest) return;
        setState({ path, data, error: null, at: Date.now() });
        delay = next.current(data) ?? (!alone && settling() ? 2000 : null);
      } catch (error) {
        if (gone || mine !== newest || (error instanceof ApiError && error.aborted)) return;
        setState((s) => ({ path, data: s.path === path ? s.data : null, error, at: s.path === path ? s.at : null }));
        if (!(error instanceof ApiError) || error.status === 0 || error.status >= 500) delay = 5000;
      }
      if (delay !== null) timer = setTimeout(() => read(true), delay);
    };
    load.current = read;
    read(quiet);
    const seen = () => !alone && document.visibilityState === "visible" && read(true);
    window.addEventListener("focus", seen);
    document.addEventListener("visibilitychange", seen);
    return () => {
      gone = true;
      load.current = async () => {};
      clearTimeout(timer);
      window.removeEventListener("focus", seen);
      document.removeEventListener("visibilitychange", seen);
    };
  }, [path, quiet, alone, settling]);

  const readFor = useRef(version);
  useEffect(() => {
    if (readFor.current !== version && !alone) load.current(true);
    readFor.current = version;
  }, [version, alone]);

  const reload = useCallback((background = false) => load.current(background), []);
  const current = state.path === path;
  return { data: current ? state.data : null, error: current ? state.error : null, at: current ? state.at : null, reload };
}

/** When what these items say about themselves changes, everything else on the page is out of date. */
export function useNews(items: { id: string; status: string }[] | undefined) {
  const { changed } = useApp();
  const now = items?.map((i) => `${i.id} ${i.status}`).join();
  const before = useRef<string | undefined>(undefined);
  useEffect(() => {
    if (now === undefined) return;
    if (before.current !== undefined && before.current !== now) changed();
    before.current = now;
  }, [now, changed]);
}

export interface Paged<T> extends Loaded<Page<T>> {
  number: number;
  next: (() => void) | null;
  back: (() => void) | null;
}

/** One page of a list at a time, so that a refresh reads exactly what is shown. */
export function usePage<T>(path: string, nextIn?: (data: Page<T>) => number | null): Paged<T> {
  const [cursors, setCursors] = useState<string[]>([]);
  const loaded = useData<Page<T>>(url(path, { cursor: cursors.at(-1) }), nextIn);
  const nextCursor = loaded.data?.nextCursor;
  return {
    ...loaded,
    number: cursors.length + 1,
    next: nextCursor ? () => setCursors([...cursors, nextCursor]) : null,
    back: cursors.length ? () => setCursors(cursors.slice(0, -1)) : null,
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
      if (!(e instanceof ApiError && e.aborted)) setError(e);
    } finally {
      running.current = false;
      setBusy(false);
    }
  }, []);
  return { busy, error, run };
}

/** The value once it has stood still for a moment. */
export function useSettled<T>(value: T, ms = 300): T {
  const [settled, setSettled] = useState(value);
  useEffect(() => {
    const timer = setTimeout(() => setSettled(value), ms);
    return () => clearTimeout(timer);
  }, [value, ms]);
  return settled;
}
