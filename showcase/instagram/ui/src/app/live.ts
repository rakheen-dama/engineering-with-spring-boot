import { useCallback, useEffect, useRef, useState } from "react";
import { isAway, isCode, isDropped } from "../logic/apiError";
import { Repeating } from "../logic/repeat";

/** contracts/README.md, "Polling by the page". */
export const FEED_EVERY_MS = 3_000;
export const DRAFT_EVERY_MS = 2_000;
/** What couldn't be had is asked for again so often, while it is wanted on the screen. */
export const AGAIN_MS = 3_000;
/** A caller follow-service doesn't know is one too: at its start it is still putting the people in. */
export const ifAway = (error: unknown) => (isAway(error) || isCode(error, "person-unknown") ? AGAIN_MS : null);

/** Does something for as long as this part of the page is there (Repeating). key null: not at all; another key: anew. Returns "do it now". */
export function useRepeat(work: (again: boolean) => Promise<void>, every: () => number | null, key: string | null): () => Promise<void> {
  const latest = useRef({ work, every });
  useEffect(() => void (latest.current = { work, every }));
  const running = useRef<Repeating | null>(null);
  useEffect(() => {
    if (key === null) return;
    const mine = (running.current = new Repeating((again) => latest.current.work(again), () => latest.current.every(), document));
    mine.begin();
    return () => mine.end();
  }, [key]);
  return useCallback(() => running.current?.now() ?? Promise.resolve(), []);
}

/** Asks for something now, and again `every(data, error)` ms after each answer. The last data stay while it can't be had. */
export function useAsked<T>(ask: (again: boolean) => Promise<T>, every: (data: T | null, error: unknown) => number | null, key: string | null) {
  const [state, setState] = useState<{ key: string | null; data: T | null; error: unknown }>({ key, data: null, error: null });
  const known = useRef(state);
  const wanted = useRef(key);
  useEffect(() => void (wanted.current = key), [key]);
  const reload = useRepeat(async (again) => {
    const asked = key;
    const before = known.current.key === asked ? known.current.data : null;
    let next = { key: asked, data: before, error: null as unknown };
    try {
      next = { key: asked, data: await ask(again), error: null };
    } catch (error) {
      if (isDropped(error)) return;
      next = { key: asked, data: before, error };
    }
    if (wanted.current === asked) setState((known.current = next));
  }, () => every(known.current.data, known.current.error), key);
  return state.key === key ? { data: state.data, error: state.error, reload } : { data: null, error: null, reload };
}

/** Runs an action once at a time, whatever the number of presses, and keeps what went wrong. */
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
      if (!isDropped(e)) setError(e);
    } finally {
      running.current = false;
      setBusy(false);
    }
  }, []);
  const forget = useCallback(() => setError(null), []);
  return { busy, error, run, forget };
}
