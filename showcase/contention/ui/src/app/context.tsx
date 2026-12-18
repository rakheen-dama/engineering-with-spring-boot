import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { get, type Fact } from "./api";
import type { Meta } from "./types";

// App-wide state: the app's meta, who is buying (a name, no login: PLAN.md decision 1, a stated known limit),
// the screen's "facts" for the Behind the scenes panel, and toasts.

interface Toast {
  id: number;
  text: string;
  tone: "ok" | "error" | "info";
}

interface AppState {
  meta: Meta | null;
  buyer: string;
  setBuyer: (b: string) => void;
  facts: Fact[];
  setFacts: (facts: Fact[]) => void;
  toast: (text: string, tone?: Toast["tone"]) => void;
  toasts: Toast[];
}

const Ctx = createContext<AppState | null>(null);

export function AppProvider({ children }: { children: ReactNode }) {
  const [meta, setMeta] = useState<Meta | null>(null);
  const [buyer, setBuyerState] = useState(() => localStorage.getItem("buyer") ?? "alice");
  const [facts, setFacts] = useState<Fact[]>([]);
  const [toasts, setToasts] = useState<Toast[]>([]);
  const nextToast = useRef(1);

  useEffect(() => {
    get<Meta>("/api/meta").then(setMeta).catch(() => setMeta(null));
  }, []);

  const setBuyer = useCallback((b: string) => {
    localStorage.setItem("buyer", b);
    setBuyerState(b);
  }, []);

  const toast = useCallback((text: string, tone: Toast["tone"] = "info") => {
    const id = nextToast.current++;
    setToasts((t) => [...t, { id, text, tone }]);
    setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 4500);
  }, []);

  const value = useMemo(
    () => ({ meta, buyer, setBuyer, facts, setFacts, toast, toasts }),
    [meta, buyer, setBuyer, facts, toast, toasts],
  );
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
    setFacts(facts);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, setFacts]);
  useEffect(() => () => setFacts([]), [setFacts]);
}

/** Calls fn now and every `ms` while mounted (and whenever deps change). */
export function usePolling(fn: () => void | Promise<void>, ms: number, deps: unknown[]) {
  const saved = useRef(fn);
  saved.current = fn;
  useEffect(() => {
    let stopped = false;
    let timer: ReturnType<typeof setTimeout>;
    const tick = async () => {
      try {
        await saved.current();
      } finally {
        if (!stopped) timer = setTimeout(tick, ms);
      }
    };
    tick();
    return () => {
      stopped = true;
      clearTimeout(timer);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ms, ...deps]);
}

/** The current time, ticking once a second (for countdowns). */
export function useNow(): number {
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(t);
  }, []);
  return now;
}
