import { Failure } from "./http.ts";

export interface View<T> {
  /** What is on the screen: it stays until the next path was answered, or wasn't. */
  path: string | null;
  data: T | null;
  /** No answer to the last question. */
  offline: boolean;
  error: Failure | null;
  /** The page was hidden and has asked again: what `data` says about its age is not true any more. */
  waking: boolean;
  wanted: string | null;
}
export interface Clock { now(): number; after(ms: number, then: () => void): () => void }
export const realClock: Clock = {
  now: () => performance.now(),
  after: (ms, then) => {
    const timer = setTimeout(then, ms);
    return () => clearTimeout(timer);
  },
};
interface Options { clock?: Clock; /** With no figures for the next path, stay with those that are shown. */ stay?: boolean; pause?: () => number }

const KEPT = 8;

/**
 * Asks for one path again and again (contracts/freshness.md, "Asking"): 2 s after it asked last, never twice at once, not
 * while hidden. An answer with a lower revision than the one shown counts as none.
 */
export class Watch<T extends object> {
  view: View<T> = { path: null, data: null, offline: false, error: null, waking: false, wanted: null };
  private readonly read: (path: string, signal: AbortSignal) => Promise<T>;
  private readonly clock: Clock;
  private readonly stay: boolean;
  private readonly pause: () => number;
  private readonly kept = new Map<string, T>();
  private readonly listeners = new Set<() => void>();
  private open: AbortController | null = null;
  private unplan = () => {};
  private hidden = false;
  private busy = 0;

  constructor(read: (path: string, signal: AbortSignal) => Promise<T>, { clock = realClock, stay = false, pause = () => 1800 + Math.random() * 400 }: Options = {}) {
    this.read = read;
    this.clock = clock;
    this.stay = stay;
    this.pause = pause;
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };

  /** `null`: stop asking, and show nothing. */
  point(path: string | null) {
    if (path === this.view.wanted) return;
    this.drop();
    this.set(path === null ? { path: null, data: null, offline: false, error: null, waking: false, wanted: null } : { ...this.view, wanted: path });
    void this.ask();
  }

  hide() {
    this.hidden = true;
    this.unplan();
  }

  show() {
    this.hidden = false;
    if (this.open || this.view.wanted === null) return;
    if (this.view.data) this.set({ ...this.view, waking: true });
    void this.ask();
  }

  /** An answer to something else said how things stand now; a question under way may be older. */
  take(data: T) {
    const path = this.view.wanted;
    if (path === null) return;
    this.drop();
    this.answered(path, data);
    this.plan(this.clock.now());
  }

  private drop() {
    this.unplan();
    this.open?.abort();
    this.open = null;
  }

  private async ask() {
    const path = this.view.wanted;
    if (path === null || this.hidden || this.open) return;
    this.unplan();
    const mine = (this.open = new AbortController());
    const asked = this.clock.now();
    try {
      const data = await this.read(path, mine.signal);
      if (this.open !== mine) return;
      this.answered(path, data);
    } catch (e) {
      if (this.open !== mine) return;
      this.failed(path, e instanceof Failure ? e : new Failure(0));
    }
    this.open = null;
    this.plan(asked);
  }

  private plan(asked: number) {
    if (!this.hidden) this.unplan = this.clock.after(Math.max(0, asked + this.pause() - this.clock.now()), () => void this.ask());
  }

  private answered(path: string, data: T) {
    this.busy = 0;
    const revision = (d: T | undefined) => (d as { revision?: number } | undefined)?.revision ?? 0;
    if (revision(data) < revision(this.kept.get(path))) return this.failed(path, new Failure(0));
    this.kept.delete(path);
    this.kept.set(path, data);
    if (this.kept.size > KEPT) this.kept.delete(this.kept.keys().next().value!);
    this.set({ path, data, offline: false, error: null, waking: false, wanted: this.view.wanted });
  }

  private failed(path: string, error: Failure) {
    if (error.code === "busy" && ++this.busy < 2) return;
    if (error.code !== "busy") this.busy = 0;
    const last = this.kept.get(path) ?? null;
    const failed = { offline: true, error, waking: false };
    this.set(last === null && this.stay && this.view.data ? { ...this.view, ...failed } : { path, data: last, wanted: this.view.wanted, ...failed });
  }

  private set(view: View<T>) {
    this.view = view;
    this.listeners.forEach((l) => l());
  }
}
