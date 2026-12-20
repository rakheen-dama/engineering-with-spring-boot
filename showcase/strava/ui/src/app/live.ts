import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import { ApiError } from "../logic/apiError";
import { POLL_DEADLINE_MS, type Client } from "./api";

export const ClientContext = createContext<Client | null>(null);

export function useClient(): Client {
  const client = useContext(ClientContext);
  if (!client) throw new Error("no client here");
  return client;
}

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
  reload: () => Promise<void>;
}

/** Reads a path now and then again `every(data, error)` ms after each answer. null: not at all. */
export function useLive<T>(path: string | null, every: (data: T | null, error: unknown) => number | null = () => null, poll = false): Live<T> {
  const client = useClient();
  const [state, setState] = useState<{ path: string | null; data: T | null; error: unknown }>({ path, data: null, error: null });
  const known = useRef(state);
  const asked = useRef(0);
  const set = (next: typeof state) => setState((known.current = next));
  const reload = useRepeat(async (again) => {
    const mine = ++asked.current;
    const before = known.current.path === path ? known.current.data : null;
    try {
      const data = await client.get<T>(path!, { background: again, ...(poll ? { deadlineMs: POLL_DEADLINE_MS } : {}) });
      if (mine === asked.current) set({ path, data, error: null });
    } catch (error) {
      if (mine === asked.current && !(error instanceof ApiError && error.dropped)) set({ path, data: before, error });
    }
  }, () => every(known.current.data, known.current.error), path);
  return useMemo(() => (state.path === path ? { data: state.data, error: state.error, reload } : { data: null, error: null, reload }), [state, path, reload]);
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
  return { busy, error, run };
}
