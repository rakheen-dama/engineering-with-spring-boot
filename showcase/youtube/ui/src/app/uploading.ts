import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Announcement } from "../logic/announcement";
import { ApiError } from "../logic/apiError";
import { fingerprint } from "../logic/fingerprint";
import { sendPart } from "../logic/sendPart";
import { sameFile, UploadJob, type Door, type JobView } from "../logic/uploadJob";
import type { Draft } from "../logic/uploadPlan";
import type { Client } from "./api";
import type { Addresses, Finished, Upload } from "./types";

// The one upload this page is busy with. It lives above the screens, so it goes on while the maker looks at something else.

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
  send: sendPart,
  pause,
  now: () => performance.now(),
});

export interface Uploading {
  job: JobView | null;
  /** Something is being looked at, opened or sent: another file has to wait. */
  busy: boolean;
  start: (file: File, draft: Draft) => Promise<void>;
  /** False when it isn't the file this upload began with: then nothing is sent. */
  goOn: (file: File, clipId: string) => Promise<boolean>;
  again: () => void;
  discard: () => Promise<void>;
  dismiss: () => void;
}

export function useUploads(client: Client): Uploading {
  const [view, setView] = useState<JobView | null>(null);
  const [opening, setOpening] = useState(false);
  const job = useRef<UploadJob | null>(null);
  const claimed = useRef(false);
  const here = useRef(true);
  const announcement = useMemo(() => new Announcement((announced, key) => client.post<Upload>("/api/uploads", announced, { key })), [client]);

  const take = useCallback((file: File, upload: Upload, goingOn: boolean) => {
    const mine = new UploadJob(doorOf(client), file, file.name, upload, goingOn, (v) => job.current === mine && setView(v));
    job.current?.leave();
    job.current = mine;
    setView(mine.view);
    void mine.go();
  }, [client]);

  /** From the choice of a file until its first part leaves: one at a time, like the sending. */
  const alone = useCallback(async (begin: () => Promise<{ file: File; upload: Upload; goingOn: boolean } | null>): Promise<boolean> => {
    if (claimed.current || job.current?.active) return true;
    claimed.current = true;
    setOpening(true);
    try {
      const begun = await begin();
      if (begun && here.current) take(begun.file, begun.upload, begun.goingOn);
      return begun !== null;
    } finally {
      claimed.current = false;
      setOpening(false);
    }
  }, [take]);

  const start = useCallback(async (file: File, draft: Draft) => void (await alone(async () => {
    const print = await fingerprint(file);
    const upload = await announcement.open({ title: draft.title.trim(), summary: draft.summary.trim(), sizeBytes: file.size, fingerprint: print });
    return { file, upload, goingOn: upload.stored.length > 0 };
  })), [alone, announcement]);

  const goOn = useCallback((file: File, clipId: string) => alone(async () => {
    const upload = await client.get<Upload>(`/api/uploads/${clipId}`);
    return (await sameFile(file, upload)) ? { file, upload, goingOn: true } : null;
  }), [alone, client]);
  const again = useCallback(() => {
    if (!claimed.current) void job.current?.go();
  }, []);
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

  const busy = opening || view?.phase === "sending" || view?.phase === "finishing";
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
  useEffect(() => {
    here.current = true;
    return () => {
      here.current = false;
      job.current?.leave();
      job.current = null;
    };
  }, []);

  return useMemo(() => ({ job: view, busy, start, goOn, again, discard, dismiss }), [view, busy, start, goOn, again, discard, dismiss]);
}

/** Reads this again whenever the upload of this page gets to another stage: nobody else would say so, and asking again and again wouldn't end. */
export function useStages(phase: JobView["phase"] | undefined, reload: () => Promise<void>) {
  const before = useRef(phase);
  useEffect(() => {
    if (before.current !== phase) void reload();
    before.current = phase;
  }, [phase, reload]);
}
