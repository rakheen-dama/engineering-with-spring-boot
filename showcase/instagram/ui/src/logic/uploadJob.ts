import type { Addresses, Draft, Upload } from "../app/types.ts";
import { ApiError } from "./apiError.ts";
import { fingerprint } from "./fingerprint.ts";
import type { Lanes } from "./lanes.ts";
import { partRange, partStates, wantAddresses, type PartState } from "./uploadPlan.ts";

// One file, from its first part to "that was all of it": parts go straight to storage through signed addresses, each sent
// again by itself three times. What storage has decides where it goes on, never what this page remembers.

/** Status 0: no answer. */
export interface Sent { status: number; etag: string | null }

/** What it needs from outside; the tests bring their own. */
export interface Door {
  upload(id: string): Promise<Upload>;
  addresses(id: string, fingerprint: string, parts: number[]): Promise<Addresses>;
  report(id: string, part: number, etag: string): Promise<void>;
  finish(id: string): Promise<Draft>;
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
  fileName: string;
  sizeBytes: number;
  partBytes: number;
  parts: PartState[];
  phase: Phase;
  /** Why it stopped. */
  error: unknown;
  /** It stopped because nothing got through to storage. */
  unreached: boolean;
  sentBytes: number;
  /** Bytes of the parts on their way that have gone. */
  under: ReadonlyMap<number, number>;
  /** How often in a row the last step had no answer. It is asked again by itself. */
  unanswered: number;
  /** As it was once it was finished. */
  draft: Draft | null;
}

/** Before each of the three more tries. */
export const PAUSES_MS = [1000, 3000, 9000];
/** Between two askings of the last step, which may be repeated as often as one likes; the last one from then on. */
export const FINISH_PAUSES_MS = [1000, 2000, 4000, 8000, 16_000, 30_000];
export const PARTS_AT_ONCE = 3;
/** An address is good for an hour. This is measured here, so a wrong clock doesn't matter. */
const FRESH_MS = 50 * 60_000;
const FINISHING_ROUNDS = 3;

/** The browser can't read it any more: changed, moved or deleted since it was chosen. */
export class FileGone extends Error {}

export async function readable<T>(read: Promise<T>): Promise<T> {
  try {
    return await read;
  } catch (e) {
    throw e instanceof DOMException ? new FileGone() : e;
  }
}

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
  private readonly lanes: Lanes;
  private readonly file: Blob;
  private readonly print: string;
  private readonly changed: (view: JobView) => void;
  private readonly urls = new Map<number, { url: string; since: number }>();
  private readonly under = new Map<number, number>();
  /** Parts some worker has taken; they say "waiting" until they have a lane. */
  private readonly taken = new Set<number>();
  private asking: Promise<void> | null = null;
  private cut = new AbortController();
  /** Ends the pause before the next asking. */
  private wake = new AbortController();

  constructor(door: Door, lanes: Lanes, file: Blob, fileName: string, upload: Upload, changed: (view: JobView) => void) {
    this.door = door;
    this.lanes = lanes;
    this.file = file;
    this.print = upload.fingerprint;
    this.changed = changed;
    this.view = { id: upload.draftId, fileName, sizeBytes: upload.sizeBytes, partBytes: upload.partBytes, parts: partStates(upload), phase: "stopped", error: null, unreached: false, sentBytes: 0, under: this.under, unanswered: 0, draft: null };
    this.view.sentBytes = this.count();
  }

  get active() {
    return this.view.phase === "sending" || this.view.phase === "finishing";
  }

  /** Sends what is missing and finishes. Resolves when nothing more happens by itself. */
  async go(): Promise<void> {
    if (this.active || this.view.phase === "done" || this.view.phase === "gone") return;
    const again = this.view.error !== null;
    this.cut = new AbortController();
    this.taken.clear();
    this.set({ phase: "sending", error: null, unreached: false, unanswered: 0 });
    try {
      if (again) this.set({ parts: partStates(await this.door.upload(this.view.id)) });
      await this.sendAndFinish();
    } catch (e) {
      this.ended(e);
    }
  }

  /** It is discarded: nothing more is sent. */
  abandon() {
    this.cut.abort();
    this.set({ phase: "gone", error: null });
  }

  /** The draft has moved on, whoever finished it: there is nothing more to do. */
  over() {
    if (this.view.phase === "done" || this.view.phase === "gone") return;
    this.cut.abort();
    this.set({ phase: "done", parts: this.view.parts.map(() => "sent"), error: null });
  }

  /** The network is back: no need to wait any longer. */
  hurry() {
    this.wake.abort();
  }

  /** Somebody else is here now. */
  leave() {
    this.cut.abort();
  }

  private async sendAndFinish() {
    for (let round = 1; ; round++) {
      await this.sendAll();
      this.cut.signal.throwIfAborted();
      this.set({ phase: "finishing" });
      try {
        const draft = await this.finish();
        if (this.view.phase === "finishing") this.set({ phase: "done", draft });
        return;
      } catch (e) {
        const missing = e instanceof ApiError && e.code === "parts-missing" ? (e.problem.missing ?? []) : [];
        if (missing.length === 0 || round === FINISHING_ROUNDS) throw e;
        missing.forEach((p) => this.taken.delete(p));
        this.set({ phase: "sending", parts: this.view.parts.map((s, i) => (missing.includes(i + 1) ? "waiting" : s)) });
      }
    }
  }

  /** For as long as the page is open: every part is there, and its owner believes it is posted. */
  private async finish(): Promise<Draft> {
    for (let tries = 0; ; tries++) {
      try {
        return await this.door.finish(this.view.id);
      } catch (e) {
        this.cut.signal.throwIfAborted();
        if (!(e instanceof ApiError) || !e.maybeLater) throw e;
      }
      this.set({ unanswered: tries + 1 });
      this.wake = new AbortController();
      await this.door.pause(FINISH_PAUSES_MS[Math.min(tries, FINISH_PAUSES_MS.length - 1)], AbortSignal.any([this.cut.signal, this.wake.signal])).catch(() => this.cut.signal.throwIfAborted());
    }
  }

  private async sendAll() {
    const worker = async () => {
      for (let part = this.next(); part; part = this.next()) await this.sendPart(part);
    };
    try {
      await Promise.all(Array.from({ length: PARTS_AT_ONCE }, worker));
    } catch (e) {
      const why = this.cut.signal.aborted ? this.cut.signal.reason : e;
      this.cut.abort(why); // the other two stop as well
      throw why;
    }
  }

  private next(): number | null {
    if (this.cut.signal.aborted) return null;
    const i = this.view.parts.findIndex((s, i) => s === "waiting" && !this.taken.has(i + 1));
    if (i < 0) return null;
    this.taken.add(i + 1);
    return i + 1;
  }

  private async sendPart(part: number) {
    const signal = this.cut.signal;
    const [from, to] = partRange(part, this.view.sizeBytes, this.view.partBytes);
    let refused = 0;
    for (let tries = 0; ; ) {
      let last: unknown;
      try {
        const sent = await this.lanes.in(async () => {
          signal.throwIfAborted();
          const url = await this.addressFor(part);
          signal.throwIfAborted();
          this.mark(part, "sending");
          return this.door.send(url, this.file.slice(from, to), (bytes) => this.progress(part, bytes), signal);
        });
        signal.throwIfAborted();
        if (sent.status === 200) {
          if (await this.reported(part, sent.etag)) {
            signal.throwIfAborted();
            return this.mark(part, "sent");
          }
          last = new Stop(null, true); // storage says it hasn't got it: once more
        } else if (sent.status === 403) {
          // The address has run out: a fresh one, which isn't a try. Refused again and again it is something else.
          this.urls.delete(part);
          if (++refused <= 2) continue;
          last = new Stop(null, true);
        } else if (sent.status === 404) {
          // Finished or discarded elsewhere; post-service knows which.
          await this.door.upload(this.view.id);
          last = new Stop(null, true);
        } else if (sent.status === 413) throw new Stop(new ApiError(413, { code: "body-too-large", detail: "Storage refused a part as too large." }));
        else {
          // To the browser a file it can't read looks like a line that is cut.
          if (sent.status === 0) await readable(this.file.slice(from, from + 1).arrayBuffer());
          last = new Stop(null, true);
        }
      } catch (e) {
        if (signal.aborted) throw signal.reason;
        // "Finished", "discarded" and "another file" are answers; an outage is worth another try.
        if (e instanceof Stop || !(e instanceof ApiError) || !e.maybeLater) throw e;
        last = e;
      }
      this.mark(part, "waiting");
      if (tries === PAUSES_MS.length) throw last;
      await this.door.pause(PAUSES_MS[tries++], signal);
    }
  }

  /** False only when post-service has looked and storage hasn't got this part. Any other failure doesn't matter: finishing looks at storage. */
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
    const missing = this.view.parts.flatMap((s, i) => (s === "sent" ? [] : [i + 1]));
    const since = this.door.now();
    const { items } = await this.door.addresses(this.view.id, this.print, wantAddresses(part, missing, good));
    for (const { part, url } of items) this.urls.set(part, { url, since });
  }

  private ended(e: unknown) {
    if (this.view.phase === "gone" || this.view.phase === "done") return;
    const error = e instanceof Stop ? e.cause : e;
    const parts = this.view.parts.map((s) => (s === "sending" ? "waiting" : s));
    this.under.clear();
    const code = error instanceof ApiError ? error.code : undefined;
    if (code === "draft-finished") return this.set({ phase: "done", parts: parts.map(() => "sent"), error: null });
    if (code === "not-found") return this.set({ phase: "gone", parts, error: null });
    this.set({ phase: "stopped", parts, error: error ?? new Error("storage"), unreached: e instanceof Stop && e.unreached });
  }

  private mark(part: number, state: PartState) {
    this.under.delete(part);
    if (this.view.parts[part - 1] !== state) this.set({ parts: this.view.parts.with(part - 1, state) });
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

/** Looks at the file before anything is asked or sent: false when it isn't the one this upload began with. */
export async function sameFile(file: Blob, upload: Pick<Upload, "sizeBytes" | "fingerprint">): Promise<boolean> {
  return file.size === upload.sizeBytes && (await fingerprint(file)) === upload.fingerprint;
}
