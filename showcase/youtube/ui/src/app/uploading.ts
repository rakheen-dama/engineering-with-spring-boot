import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Announcement } from "../logic/announcement";
import { ApiError } from "../logic/apiError";
import { fingerprint } from "../logic/fingerprint";
import { UploadJob, type Door, type JobView } from "../logic/uploadJob";
import type { Draft } from "../logic/uploadPlan";
import type { Client } from "./api";
import type { Addresses, Finished, Upload } from "./types";

// The one upload this page is busy with. It lives above the screens, so it goes on while the maker looks at something else.

/** Two minutes a part (contracts/README.md, "Timeouts"). */
const PART_DEADLINE_MS = 120_000;

/** XMLHttpRequest, because fetch can't tell how far a body has got. */
const put: Door["send"] = (url, bytes, progress, signal) =>
  new Promise((resolve) => {
    const xhr = new XMLHttpRequest();
    const none = () => resolve({ status: 0, etag: null });
    const stop = () => xhr.abort();
    signal.addEventListener("abort", stop, { once: true });
    xhr.onloadend = () => signal.removeEventListener("abort", stop);
    xhr.upload.onprogress = (e) => progress(e.loaded);
    xhr.onload = () => resolve({ status: xhr.status, etag: xhr.getResponseHeader("ETag") });
    xhr.onerror = xhr.onabort = xhr.ontimeout = none;
    xhr.open("PUT", url);
    xhr.timeout = PART_DEADLINE_MS;
    xhr.send(bytes);
  });

const pause: Door["pause"] = (ms, signal) =>
  new Promise((resolve, reject) => {
    const timer = setTimeout(resolve, ms);
    signal.addEventListener("abort", () => (clearTimeout(timer), reject(signal.reason)), { once: true });
  });

const doorOf = (client: Client): Door => ({
  upload: (id) => client.get<Upload>(`/api/uploads/${id}`),
  addresses: (id, print, parts) => client.post<Addresses>(`/api/uploads/${id}/addresses`, { fingerprint: print, parts }),
  report: async (id, part, etag) => void (await client.put(`/api/uploads/${id}/parts/${part}`, { etag })),
  finish: (id) => client.post<Finished>(`/api/uploads/${id}/finish`),
  send: put,
  pause,
  now: () => performance.now(),
});

export interface Uploading {
  job: JobView | null;
  /** Something is on its way: another file has to wait. */
  busy: boolean;
  start: (file: File, draft: Draft) => Promise<void>;
  goOn: (file: File, upload: Upload) => void;
  again: () => void;
  discard: () => Promise<void>;
  dismiss: () => void;
}

export function useUploads(client: Client): Uploading {
  const [view, setView] = useState<JobView | null>(null);
  const job = useRef<UploadJob | null>(null);
  const announcement = useMemo(() => new Announcement((announced, key) => client.post<Upload>("/api/uploads", announced, { key })), [client]);

  const take = useCallback((file: File, upload: Upload, goingOn: boolean) => {
    const mine = new UploadJob(doorOf(client), file, file.name, upload, goingOn, (v) => job.current === mine && setView(v));
    job.current = mine;
    setView(mine.view);
    void mine.go();
  }, [client]);

  const start = useCallback(async (file: File, draft: Draft) => {
    const print = await fingerprint(file);
    const upload = await announcement.open({ title: draft.title.trim(), summary: draft.summary.trim(), sizeBytes: file.size, fingerprint: print });
    take(file, upload, upload.stored.length > 0);
  }, [announcement, take]);

  const goOn = useCallback((file: File, upload: Upload) => take(file, upload, true), [take]);
  const again = useCallback(() => void job.current?.go(), []);
  const dismiss = useCallback(() => {
    job.current = null;
    setView(null);
  }, []);
  const discard = useCallback(async () => {
    const mine = job.current;
    if (!mine) return;
    try {
      await client.delete(`/api/uploads/${mine.view.id}`);
    } catch (e) {
      if (!(e instanceof ApiError && e.code === "not-found")) throw e;
    }
    mine.abandon();
  }, [client]);

  const busy = view?.phase === "sending" || view?.phase === "finishing";
  const stopped = view?.phase === "stopped" && (view.unreached || (view.error instanceof ApiError && view.error.status === 0));
  useEffect(() => {
    if (!stopped) return;
    window.addEventListener("online", again);
    return () => window.removeEventListener("online", again);
  }, [stopped, again]);
  useEffect(() => {
    if (!busy) return;
    const warn = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [busy]);
  useEffect(() => () => {
    job.current?.leave();
    job.current = null;
  }, []);

  return useMemo(() => ({ job: view, busy, start, goOn, again, discard, dismiss }), [view, busy, start, goOn, again, discard, dismiss]);
}
