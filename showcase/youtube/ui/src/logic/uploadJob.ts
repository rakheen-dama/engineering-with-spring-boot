import { ApiError } from "./apiError.ts";
import { fingerprint } from "./fingerprint.ts";
import { partRange, partStates, wantAddresses, type PartState } from "./uploadPlan.ts";
import type { Addresses, Finished, Upload } from "../app/types.ts";

// One upload, from its first part to "that was all of it": parts go straight to storage through signed addresses, three at a
// time, each sent again by itself three times. What storage has decides where it goes on, never what this page remembers.

export interface Sent {
  /** 0: no answer. */
  status: number;
  etag: string | null;
}

/** What it needs from outside; the tests bring their own. */
export interface Door {
  upload(id: string): Promise<Upload>;
  addresses(id: string, fingerprint: string, parts: number[]): Promise<Addresses>;
  report(id: string, part: number, etag: string): Promise<void>;
  finish(id: string): Promise<Finished>;
  send(url: string, bytes: Blob, progress: (bytes: number) => void, signal: AbortSignal): Promise<Sent>;
  pause(ms: number, signal: AbortSignal): Promise<void>;
  now(): number;
}

export type Phase =
  | "sending"
  | "finishing"
  | "done"
  | "stopped" // nothing more happens by itself; `go` goes on
  | "gone"; // discarded, here or elsewhere

export interface JobView {
  id: string;
  title: string;
  fileName: string;
  sizeBytes: number;
  partBytes: number;
  parts: PartState[];
  /** When going on with one: how many parts were there before. */
  already: number | null;
  phase: Phase;
  /** Why it stopped. */
  error: unknown;
  /** Parts stopped because nothing got through to storage. */
  unreached: boolean;
  sentBytes: number;
  finished: Finished | null;
}

const AT_ONCE = 3;
/** Before each of the three more tries. */
export const PAUSES_MS = [1000, 3000, 9000];
/** An address is good for an hour. This is measured here, so a wrong clock doesn't matter. */
const FRESH_MS = 50 * 60_000;
const FINISHING_ROUNDS = 3;

class Stop extends Error {
  readonly cause: unknown;
  readonly unreached: boolean;
  constructor(cause: unknown, unreached = false) {
    super("stopped");
    this.cause = cause;
    this.unreached = unreached;
  }
}

export class UploadJob {
  view: JobView;
  private readonly door: Door;
  private readonly file: Blob;
  private readonly print: string;
  private readonly changed: (view: JobView) => void;
  private readonly urls = new Map<number, { url: string; since: number }>();
  private readonly under = new Map<number, number>();
  private asking: Promise<void> | null = null;
  private cut = new AbortController();

  constructor(door: Door, file: Blob, fileName: string, upload: Upload, goingOn: boolean, changed: (view: JobView) => void) {
    this.door = door;
    this.file = file;
    this.print = upload.fingerprint;
    this.changed = changed;
    this.view = {
      id: upload.clipId, title: upload.title, fileName, sizeBytes: upload.sizeBytes, partBytes: upload.partBytes, parts: partStates(upload), already: goingOn ? upload.stored.length : null,
      phase: "stopped", error: null, unreached: false, sentBytes: 0, finished: null,
    };
    this.view.sentBytes = this.count();
  }

  get active() {
    return this.view.phase === "sending" || this.view.phase === "finishing";
  }

  /** Sends what is missing and finishes. Resolves when there is nothing more to do by itself. */
  async go(): Promise<void> {
    if (this.active || this.view.phase === "done" || this.view.phase === "gone") return;
    const again = this.view.error !== null;
    this.cut = new AbortController();
    this.set({ phase: "sending", error: null, unreached: false });
    try {
      if (again) {
        const now = await this.door.upload(this.view.id);
        this.set({ parts: partStates(now) });
      }
      await this.sendAndFinish();
    } catch (e) {
      this.ended(e);
    }
  }

  /** The maker discards it: nothing more is sent. */
  abandon() {
    this.cut.abort();
    this.set({ phase: "gone", error: null });
  }

  /** The page goes away, or somebody else sits down. */
  leave() {
    this.cut.abort();
  }

  private async sendAndFinish() {
    for (let round = 1; ; round++) {
      await this.sendAll();
      this.set({ phase: "finishing" });
      try {
        const finished = await this.door.finish(this.view.id);
        this.set({ phase: "done", finished });
        return;
      } catch (e) {
        const missing = e instanceof ApiError && e.code === "parts-missing" ? (e.problem.missing ?? []) : [];
        if (missing.length === 0 || round === FINISHING_ROUNDS) throw e;
        this.set({ phase: "sending", parts: this.view.parts.map((s, i) => (missing.includes(i + 1) ? "waiting" : s)) });
      }
    }
  }

  private async sendAll() {
    const worker = async () => {
      for (let part = this.next(); part; part = this.next()) await this.sendPart(part);
    };
    try {
      await Promise.all(Array.from({ length: AT_ONCE }, worker));
    } catch (e) {
      const why = this.cut.signal.aborted ? this.cut.signal.reason : e;
      this.cut.abort(why); // the other two stop as well
      throw why;
    }
  }

  private next(): number | null {
    const i = this.view.parts.indexOf("waiting");
    if (i < 0 || this.cut.signal.aborted) return null;
    this.mark(i + 1, "sending");
    return i + 1;
  }

  private async sendPart(part: number) {
    const signal = this.cut.signal;
    const [from, to] = partRange(part, this.view.sizeBytes, this.view.partBytes);
    let refused = 0;
    for (let tries = 0; ; ) {
      let last: unknown;
      try {
        const url = await this.addressFor(part);
        signal.throwIfAborted();
        const sent = await this.door.send(url, this.file.slice(from, to), (bytes) => this.progress(part, bytes), signal);
        signal.throwIfAborted();
        if (sent.status === 200) {
          if (await this.reported(part, sent.etag)) return this.mark(part, "sent");
          last = new Stop(null, true); // storage says it hasn't got it: once more
        } else if (sent.status === 403) {
          // The address has run out: a fresh one, which isn't a try. Refused again and again it is something else.
          this.urls.delete(part);
          if (++refused <= 2) continue;
          last = new Stop(null, true);
        } else if (sent.status === 404) {
          // Finished or discarded elsewhere; video-service knows which.
          await this.door.upload(this.view.id);
          last = new Stop(null, true);
        } else if (sent.status === 413) {
          throw new Stop(new ApiError(413, "Too large", "Storage refused a part as too large.", null, { code: "body-too-large" }));
        } else last = new Stop(null, true);
      } catch (e) {
        if (signal.aborted) throw signal.reason;
        // "Finished", "discarded" and "another file" are answers; an outage is worth another try.
        if (e instanceof Stop || !(e instanceof ApiError) || !e.maybeLater) throw e;
        last = e;
      }
      this.progress(part, 0);
      if (tries === PAUSES_MS.length) throw last;
      await this.door.pause(PAUSES_MS[tries++], signal);
    }
  }

  /** False only when video-service has looked and storage hasn't got this part. Any other failure doesn't matter: finishing looks at storage. */
  private async reported(part: number, etag: string | null): Promise<boolean> {
    if (!etag) return true;
    try {
      await this.door.report(this.view.id, part, etag);
      return true;
    } catch (e) {
      return !(e instanceof ApiError && e.code === "part-not-stored");
    }
  }

  private async addressFor(part: number): Promise<string> {
    const good = (p: number) => {
      const a = this.urls.get(p);
      return a !== undefined && this.door.now() - a.since < FRESH_MS;
    };
    while (!good(part)) {
      if (this.asking) {
        await this.asking.catch(() => {});
        if (good(part)) break;
      }
      this.asking ??= this.ask(part, good).finally(() => (this.asking = null));
      await this.asking;
    }
    return this.urls.get(part)!.url;
  }

  private async ask(part: number, good: (p: number) => boolean) {
    const waiting = this.view.parts.flatMap((s, i) => (s === "sent" ? [] : [i + 1]));
    const since = this.door.now();
    const { items } = await this.door.addresses(this.view.id, this.print, wantAddresses(part, waiting, good));
    for (const { part, url } of items) this.urls.set(part, { url, since });
  }

  private ended(e: unknown) {
    if (this.view.phase === "gone") return;
    const error = e instanceof Stop ? e.cause : e;
    const parts = this.view.parts.map((s) => (s === "sending" ? "waiting" : s));
    this.under.clear();
    const code = error instanceof ApiError ? error.code : undefined;
    if (code === "upload-finished") return this.set({ phase: "done", parts: parts.map(() => "sent"), error: null });
    if (code === "not-found") return this.set({ phase: "gone", parts, error: null });
    this.set({ phase: "stopped", parts, error: error ?? new Error("storage"), unreached: e instanceof Stop && e.unreached });
  }

  private mark(part: number, state: PartState) {
    this.under.delete(part);
    this.set({ parts: this.view.parts.with(part - 1, state) });
  }

  private progress(part: number, bytes: number) {
    this.under.set(part, bytes);
    this.set({});
  }

  private count(): number {
    const { parts, sizeBytes, partBytes } = this.view;
    return parts.reduce((sum, s, i) => {
      const [from, to] = partRange(i + 1, sizeBytes, partBytes);
      return sum + (s === "sent" ? to - from : s === "sending" ? Math.min(to - from, this.under.get(i + 1) ?? 0) : 0);
    }, 0);
  }

  private set(change: Partial<JobView>) {
    this.view = { ...this.view, ...change };
    this.view.sentBytes = this.count();
    this.changed(this.view);
  }
}

/** Looks at the file before anything is asked or sent: null when it isn't the one this upload began with. */
export async function sameFile(file: Blob, upload: Upload): Promise<boolean> {
  return file.size === upload.sizeBytes && (await fingerprint(file)) === upload.fingerprint;
}
