import { createContext, useCallback, useContext, useMemo, useRef, useState, type ReactNode } from "react";
import { get } from "./api";
import { usePolling } from "./hooks";
import type { CatalogView, Meta, State } from "./types";

// What every part of the page shares: the state (polled every 2 s: the dashboard re-reads the tools, so it stays
// right when apps are started or stopped from a terminal), the catalogue, the action drawer and the confirm dialog.

export interface Confirm {
  title: string;
  body: ReactNode;
  confirm: string;
  destructive?: boolean;
  /** When set, the user must type this before the confirm button works (reset). */
  typeToConfirm?: string;
  onConfirm: () => void;
}

interface Ctx {
  state: State | null;
  stateError: unknown;
  catalog: CatalogView | null;
  catalogError: unknown;
  metaError: unknown;
  meta: Meta | null;
  refresh: () => Promise<void>;
  refreshCatalog: () => Promise<void>;
  openAction: string | null;
  setOpenAction: (id: string | null) => void;
  confirm: Confirm | null;
  ask: (c: Confirm | null) => void;
}

const AppCtx = createContext<Ctx | null>(null);

export function AppProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<State | null>(null);
  const [stateError, setStateError] = useState<unknown>(null);
  const [catalog, setCatalog] = useState<CatalogView | null>(null);
  const [meta, setMeta] = useState<Meta | null>(null);
  const [catalogError, setCatalogError] = useState<unknown>(null);
  const [metaError, setMetaError] = useState<unknown>(null);
  const stateRequest = useRef(0);
  const [openAction, setOpenAction] = useState<string | null>(null);
  const [confirm, ask] = useState<Confirm | null>(null);
  const metaLoaded = useRef(false);

  // A poll and an action's refresh can overlap: only the newest request's answer is kept, so an older snapshot
  // (from before the action) never replaces a newer one.
  const refresh = useCallback(async () => {
    const n = ++stateRequest.current;
    try {
      const next = await get<State>("/api/state", true);
      if (n !== stateRequest.current) return;
      setState(next);
      setStateError(null);
    } catch (e) {
      if (n === stateRequest.current) setStateError(e);
    }
  }, []);

  const refreshCatalog = useCallback(async () => {
    try {
      setCatalog(await get<CatalogView>("/api/catalog", true));
      setCatalogError(null);
    } catch (e) {
      setCatalogError(e);
    }
    if (!metaLoaded.current) {
      try {
        setMeta(await get<Meta>("/api/meta", true));
        setMetaError(null);
        metaLoaded.current = true;
      } catch (e) {
        setMetaError(e);
      }
    }
  }, []);

  usePolling(refresh, 2000);
  usePolling(refreshCatalog, 10000);

  const value = useMemo(
    () => ({ state, stateError, catalog, catalogError, meta, metaError, refresh, refreshCatalog, openAction, setOpenAction, confirm, ask }),
    [state, stateError, catalog, catalogError, meta, metaError, refresh, refreshCatalog, openAction, confirm],
  );
  return <AppCtx.Provider value={value}>{children}</AppCtx.Provider>;
}

export function useApp(): Ctx {
  const ctx = useContext(AppCtx);
  if (!ctx) throw new Error("useApp outside AppProvider");
  return ctx;
}
