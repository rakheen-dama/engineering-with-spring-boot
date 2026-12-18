import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import { ApiError } from "../logic/apiError";
import type { Client } from "./api";

export const ClientContext = createContext<Client | null>(null);

export function useClient(): Client {
  const client = useContext(ClientContext);
  if (!client) throw new Error("no client here");
  return client;
}

export interface Live<T> {
  data: T | null;
  /** The newest answer's; what is in `data` stays. */
  error: unknown;
  /** When `data` was read. */
  at: number | null;
  reload: () => Promise<void>;
}

/**
 * Reads a path now and then again `every(data)` milliseconds after each answer; null: that was all. Nothing is asked while
 * the tab is hidden, and at once when it is shown again. After an outage it leaves at least 2 s.
 */
export function useLive<T>(path: string | null, every: (data: T | null, error: unknown) => number | null = () => null): Live<T> {
  const client = useClient();
  const [state, setState] = useState<{ path: string | null; data: T | null; error: unknown; at: number | null }>({ path, data: null, error: null, at: null });
  const next = useRef(every);
  next.current = every;
  const load = useRef<(background: boolean) => Promise<void>>(async () => {});

  useEffect(() => {
    if (path === null) return;
    let gone = false;
    let newest = 0;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let due = false;
    const plan = (data: T | null, error: unknown) => {
      let ms = next.current(data, error);
      if (ms === null) return;
      if (error instanceof ApiError && error.maybeLater) ms = Math.max(ms, 2000);
      timer = setTimeout(() => (document.hidden ? (due = true) : void read(true)), ms);
    };
    let known: T | null = null;
    const read = async (background: boolean) => {
      const mine = ++newest;
      clearTimeout(timer);
      due = false;
      let error: unknown = null;
      try {
        const data = await client.get<T>(path, { background });
        if (gone || mine !== newest) return;
        known = data;
        setState({ path, data, error: null, at: Date.now() });
      } catch (e) {
        if (gone || mine !== newest || (e instanceof ApiError && e.dropped)) return;
        error = e;
        setState((s) => ({ path, data: s.path === path ? s.data : null, error: e, at: s.path === path ? s.at : null }));
      }
      plan(known, error);
    };
    load.current = read;
    void read(false);
    const shown = () => !document.hidden && due && void read(true);
    document.addEventListener("visibilitychange", shown);
    return () => {
      gone = true;
      load.current = async () => {};
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", shown);
    };
  }, [path, client]);

  const reload = useCallback(() => load.current(false), []);
  return useMemo(() => (state.path === path ? { data: state.data, error: state.error, at: state.at, reload } : { data: null, error: null, at: null, reload }), [state, path, reload]);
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
      if (!(e instanceof ApiError && e.dropped)) setError(e);
    } finally {
      running.current = false;
      setBusy(false);
    }
  }, []);
  const forget = useCallback(() => setError(null), []);
  return { busy, error, run, forget };
}
