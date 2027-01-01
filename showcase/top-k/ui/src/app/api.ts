import { useEffect, useState, useSyncExternalStore } from "react";
import { ask, type Call } from "../logic/http";
import { Memory, Watch, type View } from "../logic/watch";
import type { Fact } from "../logic/types";

// The one place the page talks to the gateway. Every call is written down for "Behind the scenes".

export interface LoggedCall extends Call { id: number }

function store<T>(value: T) {
  const listeners = new Set<() => void>();
  const subscribe = (l: () => void) => {
    listeners.add(l);
    return () => void listeners.delete(l);
  };
  return {
    get: () => value,
    set(next: T) {
      value = next;
      listeners.forEach((l) => l());
    },
    use: () => useSyncExternalStore(subscribe, () => value),
  };
}

const calls = store<readonly LoggedCall[]>([]);
let nextId = 1;
const log = (call: Call) => calls.set([{ ...call, id: nextId++ }, ...calls.get()].slice(0, 20));
export const useCalls = calls.use;

const facts = store<readonly Fact[]>([]);
export const useShownFacts = facts.use;
const NONE: readonly Fact[] = [];
/** Shows these facts in the panel for as long as this screen is there. */
export function useFacts(mine: readonly Fact[] = NONE) {
  useEffect(() => facts.set(mine), [mine]);
  useEffect(() => () => facts.set(NONE), []);
}

export const get = <T,>(path: string, signal?: AbortSignal) => ask<T>("GET", path, undefined, signal, log);
export const send = <T,>(method: "PUT" | "POST", path: string, body?: unknown) => ask<T>(method, path, body, undefined, log);

/** For as long as the page is open. The boards have one of their own: however many titles are looked at, they are never forgotten. */
const memories = { board: new Memory(), title: new Memory(), sheets: new Memory(), counting: new Memory(), desks: new Memory() };

interface Watched<T> extends View<T> {
  /** The figures are the last ones we have, and no more is known: they are dimmed, and never live. */
  stale: boolean;
  take: (data: T) => void;
}

/** What a path answers, asked again every 2 s for as long as this is on the screen and the tab is seen. */
export function useWatch<T extends object>(what: keyof typeof memories, path: string | null, stay = false): Watched<T> {
  const [watch] = useState(() => new Watch<T>(get, { stay, memory: memories[what] }));
  const view = useSyncExternalStore(watch.subscribe, () => watch.view);
  useEffect(() => watch.point(path), [watch, path]);
  useEffect(() => {
    const seen = () => (document.hidden ? watch.hide() : watch.show());
    seen();
    document.addEventListener("visibilitychange", seen);
    return () => {
      document.removeEventListener("visibilitychange", seen);
      watch.point(null);
    };
  }, [watch]);
  return { ...view, stale: view.offline || view.waking, take: (data) => watch.take(data) };
}
