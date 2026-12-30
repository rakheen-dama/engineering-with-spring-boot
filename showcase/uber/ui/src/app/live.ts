import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import { ApiError } from "../logic/apiError";
import type { Client } from "./api";

export const ClientContext = createContext<Client | null>(null);

export function useClient(): Client {
  const client = useContext(ClientContext);
  if (!client) throw new Error("no client here");
  return client;
}

/** contracts/README.md, "Polling by the page". */
export const POLL_MS = 2_000;

/**
 * Does something now, and again `every()` ms after it is done; null: never again. Not while the tab is hidden, and at once
 * when it is shown again. Returns "do it now".
 */
export function useRepeat(work: (again: boolean) => Promise<void>, every: () => number | null, key: string | null) {
  const latest = useRef({ work, every });
  latest.current = { work, every };
  const now = useRef<() => Promise<void>>(async () => {});
  useEffect(() => {
    if (key === null) return;
    let gone = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let planned = false;
    let running = 0;
    const run = async (again: boolean) => {
      const mine = ++running;
      clearTimeout(timer);
      planned = false;
      await latest.current.work(again);
      if (gone || mine !== running) return;
      const ms = latest.current.every();
      if (ms === null) return;
      planned = true;
      timer = setTimeout(() => !document.hidden && void run(true), ms);
    };
    now.current = () => run(false);
    void run(false);
    const shown = () => !document.hidden && planned && void run(true);
    document.addEventListener("visibilitychange", shown);
    return () => {
      gone = true;
      now.current = async () => {};
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", shown);
    };
  }, [key]);
  return useCallback(() => now.current(), []);
}

export interface Live<T> {
  data: T | null;
  /** The newest answer's; what is in `data` stays. */
  error: unknown;
  /** When `data` came, by performance.now(). */
  at: number;
  reload: () => Promise<void>;
}

/** Reads a path now and again `every(data, error)` ms after each answer. null: not at all. `keep`: another path is the same thing seen from elsewhere. */
export function useLive<T>(path: string | null, every: (data: T | null, error: unknown) => number | null = () => null, keep = false): Live<T> {
  const client = useClient();
  const [state, setState] = useState<{ path: string | null; data: T | null; error: unknown; at: number }>({ path, data: null, error: null, at: 0 });
  const known = useRef(state);
  const asked = useRef(0);
  const set = (next: typeof state) => setState((known.current = next));
  const reload = useRepeat(async (again) => {
    const mine = ++asked.current;
    try {
      const data = await client.get<T>(path!, again);
      if (mine === asked.current) set({ path, data, error: null, at: performance.now() });
    } catch (error) {
      const before = keep || known.current.path === path ? known.current : { data: null, at: 0 };
      if (mine === asked.current && !(error instanceof ApiError && error.dropped)) set({ path, data: before.data, error, at: before.at });
    }
  }, () => every(known.current.data, known.current.error), path);
  const mine = keep || state.path === path;
  return useMemo(() => ({ data: mine ? state.data : null, error: mine ? state.error : null, at: state.at, reload }), [state, mine, reload]);
}

/**
 * Runs an action once at a time, whatever the number of clicks, and keeps what went wrong. `drop`: what it was about isn't on
 * the screen any more. Then it isn't busy, and `mine()` tells the one that still runs to leave everything as it is.
 */
export function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const running = useRef<object | null>(null);
  const run = useCallback(async (action: (mine: () => boolean) => Promise<void>) => {
    if (running.current) return;
    const self = (running.current = {});
    const mine = () => running.current === self;
    setBusy(true);
    setError(null);
    try {
      await action(mine);
    } catch (e) {
      if (mine() && !(e instanceof ApiError && e.dropped)) setError(e);
    } finally {
      if (mine()) {
        running.current = null;
        setBusy(false);
      }
    }
  }, []);
  const drop = useCallback(() => {
    running.current = null;
    setBusy(false);
    setError(null);
  }, []);
  return { busy, error, run, drop };
}

/** Draws again every so often, for what counts down. */
export function useTicking(ms: number, on = true) {
  const [, tick] = useState(0);
  useEffect(() => {
    if (!on) return;
    const timer = setInterval(() => tick((n) => n + 1), ms);
    return () => clearInterval(timer);
  }, [ms, on]);
}
