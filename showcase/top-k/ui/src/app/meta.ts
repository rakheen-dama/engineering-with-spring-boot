import { createContext, useContext, useEffect, useState } from "react";
import type { Meta } from "../logic/types";
import { get } from "./api";

export const MetaContext = createContext<Meta | null>(null);
export const useMeta = () => useContext(MetaContext);

/** What is switched on. Asked until somebody answers: without it the operator's screens can't be offered. */
export function useAskedMeta(): Meta | null {
  const [meta, setMeta] = useState<Meta | null>(null);
  useEffect(() => {
    const over = new AbortController();
    let timer: ReturnType<typeof setTimeout>;
    const again = () => get<Meta>("/api/meta", over.signal).then(setMeta, () => {
      if (!over.signal.aborted) timer = setTimeout(again, 3000);
    });
    void again();
    return () => {
      over.abort();
      clearTimeout(timer);
    };
  }, []);
  return meta;
}

export const isWeb = (url: string | undefined): url is string => /^https?:/.test(url ?? "");

export function useTitle(title: string) {
  useEffect(() => {
    document.title = `${title} | Dueslip`;
  }, [title]);
}
