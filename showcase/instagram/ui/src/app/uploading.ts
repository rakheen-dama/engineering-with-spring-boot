import type { Client } from "./api";
import { forgetSending, keepSending } from "./keep";
import { hold } from "./tabs";
import type { Addresses, Draft, Upload } from "./types";
import { Announcement } from "../logic/announcement";
import { ApiError, isCode } from "../logic/apiError";
import type { DraftBook } from "../logic/draftBook";
import { fingerprint } from "../logic/fingerprint";
import { Lanes } from "../logic/lanes";
import { sendPart } from "../logic/sendPart";
import { PARTS_AT_ONCE, readable, sameFile, UploadJob, type Door, type JobView } from "../logic/uploadJob";
import { kindOf, untouched } from "../logic/uploadPlan";

const pause: Door["pause"] = (ms, signal) =>
  new Promise((resolve, reject) => {
    if (signal.aborted) return reject(signal.reason);
    const timer = setTimeout(resolve, ms);
    signal.addEventListener("abort", () => (clearTimeout(timer), reject(signal.reason)), { once: true });
  });

const doorOf = (client: Client): Door => ({
  upload: (id) => client.get<Upload>(`/api/drafts/${id}/upload`),
  addresses: (id, print, parts) => client.post<Addresses>(`/api/drafts/${id}/addresses`, { fingerprint: print, parts }),
  report: async (id, part, etag) => void (await client.put(`/api/drafts/${id}/parts/${part}`, { etag })),
  finish: (id) => client.post<Draft>(`/api/drafts/${id}/finish`),
  send: sendPart,
  pause,
  now: () => performance.now(),
});

/** The files of this page that are on their way. They go on while their owner looks at something else. */
export class Uploads {
  private readonly client: Client;
  private readonly book: DraftBook;
  private readonly announcement: Announcement;
  private readonly lanes = new Lanes(PARTS_AT_ONCE);
  private readonly jobs = new Map<string, UploadJob>();
  private views: ReadonlyMap<string, JobView> = new Map();
  private readonly listeners = new Set<() => void>();

  constructor(client: Client, book: DraftBook) {
    this.client = client;
    this.book = book;
    this.announcement = new Announcement((announced, key) => client.post<Draft>("/api/drafts", announced, { key }));
    // Whoever heard it, and from whom: one that isn't uploading any more needs nothing more from here.
    book.subscribe(() => book.all().forEach(({ id, status }) => status !== "uploading" && this.jobs.get(id)?.over()));
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  snapshot = () => this.views;
  get busy() {
    return [...this.jobs.values()].some((j) => j.active);
  }

  /** One press of Post. Resolves once the draft is there; its parts follow by themselves. */
  async start(file: File, caption: string): Promise<void> {
    const print = await readable(fingerprint(file));
    await this.announcement.open({ kind: kindOf(file)!, caption: caption.trim(), sizeBytes: file.size, fingerprint: print }, async (draft, repeated) => {
      this.book.heard(draft);
      if (draft.status !== "uploading" || this.jobs.has(draft.id)) return;
      // An earlier press may have got some of it there, or all.
      const upload = repeated ? await this.uploadOf(draft.id) : untouched(draft, print);
      if (upload) this.take(file, upload);
    });
  }

  /** After a break, with the file chosen again. False when it isn't the same one: then nothing is sent. */
  async goOn(id: string, file: File): Promise<boolean> {
    const upload = await this.uploadOf(id);
    if (!upload) return true;
    if (!(await readable(sameFile(file, upload)))) return false;
    if (!this.jobs.get(id)?.active) this.take(file, upload);
    return true;
  }

  again = (id: string) => void this.jobs.get(id)?.go();

  async discard(id: string): Promise<void> {
    try {
      await this.client.delete(`/api/drafts/${id}`);
    } catch (e) {
      if (!isCode(e, "not-found")) {
        if (isCode(e, "draft-finished")) await this.ask(id);
        throw e;
      }
    }
    this.jobs.get(id)?.abandon();
    forgetSending(id);
    this.book.gone(id);
  }

  /** The network is back. */
  online = () => {
    this.jobs.forEach((j) => j.hurry());
    for (const { view, go } of [...this.jobs.values()].map((j) => ({ view: j.view, go: () => j.go() })))
      if (view.phase === "stopped" && (view.unreached || (view.error instanceof ApiError && view.error.status === 0))) void go();
  };

  close() {
    this.jobs.forEach((j) => j.leave());
    this.jobs.clear();
  }

  private take(file: File, upload: Upload) {
    const id = upload.draftId;
    let held: Promise<() => void> | null = null;
    const job = new UploadJob(doorOf(this.client), this.lanes, file, file.name, upload, (view) => {
      const active = view.phase === "sending" || view.phase === "finishing";
      // Said to the other tabs first, then kept: whoever finds it kept finds it held too, for as long as it is sent.
      if (active && !held) (held = hold(id)).then(() => keepSending(id));
      if (!active && held) {
        // Forgotten first: another tab looks as soon as it is let go.
        void held.then((letGo) => ((view.phase === "gone" || view.phase === "done") && forgetSending(id), letGo()));
        held = null;
      }
      if (this.jobs.get(id) !== job) return;
      if (view.phase === "gone") this.book.gone(id);
      if (view.phase === "done") {
        if (view.draft) this.book.heard(view.draft);
        else if (this.book.all().some((d) => d.id === id && d.status === "uploading")) void this.ask(id); // finished elsewhere
      }
      if (view.phase === "gone" || view.phase === "done") this.jobs.delete(id);
      this.tell();
    });
    this.jobs.set(id, job);
    this.tell();
    void job.go();
  }

  /** What storage has of it; null when it was finished or discarded elsewhere meanwhile. */
  private async uploadOf(id: string): Promise<Upload | null> {
    try {
      return await this.client.get<Upload>(`/api/drafts/${id}/upload`);
    } catch (e) {
      if (!isCode(e, "draft-finished", "not-found")) throw e;
      await this.ask(id);
      return null;
    }
  }

  /** How it is with this one, if anybody can say. */
  private async ask(id: string) {
    try {
      this.book.heard(await this.client.get<Draft>(`/api/drafts/${id}`));
    } catch (e) {
      if (isCode(e, "not-found")) this.book.gone(id);
    }
  }

  private tell() {
    this.views = new Map([...this.jobs].map(([id, j]) => [id, j.view]));
    this.listeners.forEach((l) => l());
  }
}
