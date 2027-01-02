import type Hls from "hls.js";
import type { ErrorData, HlsConfig, LoadPolicy } from "hls.js";
import { sound } from "./stage";

export interface PlayerState {
  /** Its picture is there, so the still can go. */
  shown: boolean;
  playing: boolean;
  /** It should play and has nothing to. */
  waiting: boolean;
  ended: boolean;
  /** The files can't be had. */
  failed: boolean;
  /** The browser wants a press before it plays. */
  needsPress: boolean;
  time: number;
}
export const resting: PlayerState = { shown: false, playing: false, waiting: false, ended: false, failed: false, needsPress: false, time: 0 };

const AGAIN_MS = 8_000;
const policy = (maxLoadTimeMs: number): LoadPolicy => {
  const retry = { maxNumRetry: 2, retryDelayMs: 1000, maxRetryDelayMs: 4000 };
  return { default: { maxTimeToFirstByteMs: 10_000, maxLoadTimeMs, timeoutRetry: retry, errorRetry: retry } };
};
const CONFIG: Partial<HlsConfig> = {
  maxBufferLength: 15,
  maxMaxBufferLength: 20,
  backBufferLength: 15,
  capLevelToPlayerSize: true, // no more pixels than are shown
  enableWorker: false, // the pieces are MP4 already: there is nothing to repack
  manifestLoadPolicy: policy(15_000),
  playlistLoadPolicy: policy(15_000),
  fragLoadPolicy: policy(60_000),
};

/** One video element, which has an hls.js player only between `play` and `release`. */
export class Player {
  state: PlayerState = resting;
  private hls: Hls | null = null;
  private has = false;
  private wanted = false;
  private recovered = false;
  private again: ReturnType<typeof setTimeout> | undefined;
  private readonly video: HTMLVideoElement;
  private readonly url: string;
  private readonly changed: (state: PlayerState) => void;
  private readonly over: () => void;
  private readonly gone = new AbortController();

  constructor(video: HTMLVideoElement, url: string, changed: (state: PlayerState) => void, over: () => void) {
    this.video = video;
    this.url = url;
    this.changed = changed;
    this.over = over;
    const on = (name: string, act: () => void) => video.addEventListener(name, act, { signal: this.gone.signal });
    on("playing", () => this.set({ shown: true, playing: true, waiting: false, ended: false, failed: false, needsPress: false }));
    on("pause", () => this.has && this.set({ playing: false, waiting: false }));
    on("waiting", () => this.set({ waiting: true }));
    on("timeupdate", () => this.has && this.set({ time: video.currentTime }));
    on("ended", () => {
      this.wanted = false;
      this.set({ playing: false, waiting: false, ended: true });
      this.over();
    });
    on("error", () => this.has && !this.hls && this.fails()); // without hls.js the browser says so itself
  }

  play = () => {
    this.wanted = true;
    clearTimeout(this.again);
    if (this.state.failed) this.release(true);
    if (!this.has) void this.open();
    else this.start();
  };

  pause = () => {
    this.wanted = false;
    clearTimeout(this.again);
    this.set({ waiting: false });
    this.video.pause();
  };

  /** Gives the player back. Where it was is kept. */
  release = (toPlay = false) => {
    this.wanted = toPlay;
    clearTimeout(this.again);
    this.hls?.destroy();
    this.hls = null;
    if (this.has) {
      this.has = false;
      this.video.removeAttribute("src");
      this.video.load();
    }
    this.recovered = false;
    this.set({ shown: false, playing: false, waiting: false, failed: false, needsPress: false });
  };

  close() {
    this.release();
    this.gone.abort();
  }

  private async open() {
    this.has = true;
    this.set({ waiting: true });
    const from = this.state.ended ? 0 : this.state.time;
    let library: typeof import("hls.js");
    try {
      library = await import("hls.js");
    } catch {
      return this.fails();
    }
    if (!this.has || this.hls || this.gone.signal.aborted) return;
    const { default: Hls, Events } = library;
    if (!Hls.isSupported()) {
      this.video.src = this.url; // Safari on older phones plays HLS by itself
      this.video.addEventListener("loadedmetadata", () => (this.video.currentTime = from), { once: true });
    } else {
      const hls = (this.hls = new Hls({ ...CONFIG, startPosition: from }));
      hls.on(Events.ERROR, (_, data) => hls === this.hls && this.stumbled(hls, data));
      hls.loadSource(this.url);
      hls.attachMedia(this.video);
    }
    if (this.wanted) this.start();
  }

  private start() {
    this.video.muted = !sound.on;
    this.video.play().catch((e: unknown) => {
      if (!(e instanceof DOMException) || e.name !== "NotAllowedError" || !this.wanted) return;
      if (this.video.muted) return this.set({ needsPress: true, waiting: false });
      // With sound only after a press on this page: without it, then.
      sound.turn(false);
      this.start();
    });
  }

  private stumbled(hls: Hls, { fatal, type }: ErrorData) {
    if (!fatal) return;
    if (type === "mediaError" && !this.recovered) {
      this.recovered = true;
      hls.recoverMediaError();
      if (this.wanted) this.start();
      return;
    }
    this.fails();
  }

  private fails() {
    this.set({ failed: true, playing: false, waiting: false });
    clearTimeout(this.again);
    // While it is the one in view: a tab that is hidden has paused it.
    if (this.wanted) this.again = setTimeout(() => this.wanted && this.play(), AGAIN_MS);
  }

  private set(change: Partial<PlayerState>) {
    this.state = { ...this.state, ...change };
    this.changed(this.state);
  }
}
