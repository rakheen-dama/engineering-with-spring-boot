import Hls, { ErrorTypes, Events, type ErrorData, type FragLoadedData } from "hls.js";
import type { Client } from "../app/api";
import type { Fact, Heard, Quality, QualityName, Viewing, Watch } from "../app/types";
import { WatchAddress } from "../logic/address";
import { ApiError } from "../logic/apiError";
import { megabits } from "../logic/format";
import { Reporter } from "../logic/positions";
import { nothingShown, shownUntil, type Shown } from "../logic/trail";
import { hlsConfig } from "./hlsConfig";

// One opening of one clip: its address, its viewing, the player, the trail and the reports. The React part only draws
// `state` and passes on what somebody does.

export type Choice = "auto" | QualityName;

export interface ScreeningState {
  watch: Watch | null;
  /** 404: there is no such clip, or not yet. */
  missing: boolean;
  unsupported: boolean;
  /** The address couldn't be had, or the files can't and nothing is left to play. */
  cantLoad: boolean;
  openError: unknown;
  playing: boolean;
  waiting: boolean;
  ended: boolean;
  /** The browser wants a click before it plays. */
  needsClick: boolean;
  time: number;
  ahead: number;
  muted: boolean;
  choice: Choice;
  shown: Shown;
  /** Where this viewing began, if it was picked up. */
  pickedUpAt: number | null;
  /** The number came late: the clip plays from its start, and this is where somebody stopped. */
  offered: number | null;
  notSaved: boolean;
  superseded: { position: number } | null;
  goingOn: boolean;
  goOnError: unknown;
  facts: Fact[];
}

export const opening: ScreeningState = {
  watch: null, missing: false, unsupported: false, cantLoad: false, openError: null, playing: false, waiting: false, ended: false, needsClick: false, time: 0, ahead: 0, muted: false, choice: "auto",
  shown: nothingShown, pickedUpAt: null, offered: null, notSaved: false, superseded: null, goingOn: false, goOnError: null, facts: [],
};

/** How long the first picture waits for the saved position. */
const PATIENCE_MS = 4000;
const ASK_AGAIN_MS = 10_000;
/** While there is still something to play, files that failed are tried again this often. */
const TRY_ON_MS = 5000;
const SAY_SO_MS = 13_000;

export class Screening {
  state: ScreeningState = opening;
  private hls: Hls | null = null;
  private reporter: Reporter | null = null;
  private readonly gone = new AbortController();
  private readonly client: Client;
  private readonly path: string;
  private readonly video: HTMLVideoElement;
  private readonly changed: (state: ScreeningState) => void;
  /** Where the player was told to begin, and whether it is there yet. Until then the video's own clock says 0, which is nobody's position. */
  private beginsAt = 0;
  private there = false;
  private told = false;
  private address: WatchAddress | null = null;
  /** Something has been played, or somebody jumped: from then on there is something to report. */
  private begun = false;
  private gaveUp = false;
  private failingSince: number | null = null;
  private tryOn: ReturnType<typeof setTimeout> | undefined;
  private askAgain: ReturnType<typeof setTimeout> | undefined;
  private askWhenShown = false;
  private recovered = false;
  private factsBy: Record<string, Fact> = {};

  constructor(client: Client, clipId: string, video: HTMLVideoElement, changed: (state: ScreeningState) => void) {
    this.client = client;
    this.path = `/api/clips/${clipId}`;
    this.video = video;
    this.changed = changed;
    const signal = this.gone.signal;
    const on = (names: string[], act: () => void) => names.forEach((n) => video.addEventListener(n, act, { signal }));
    on(["playing"], () => {
      this.begun = this.there = true;
      this.set({ playing: true, waiting: false, ended: false, needsClick: false, cantLoad: false });
      this.reporter?.playing(this.where);
    });
    on(["play"], () => this.set({ playing: true, ended: false, needsClick: false }));
    on(["pause"], () => {
      this.follow();
      this.set({ playing: false });
      this.reporter?.stopped();
      if (this.begun) this.reporter?.report("pause", this.where());
    });
    on(["ended"], () => {
      this.follow();
      this.set({ ended: true });
      this.reporter?.report("end", this.where());
    });
    on(["seeking"], () => this.follow(true));
    on(["seeked"], () => {
      this.follow(true);
      const ours = !this.there && Math.abs(video.currentTime - this.beginsAt) < 0.5;
      this.there = true;
      if (ours) return;
      this.begun = true;
      this.reporter?.report("jump", this.where());
    });
    on(["timeupdate", "resize", "progress"], () => this.follow());
    on(["waiting"], () => {
      this.follow();
      this.set({ waiting: true, cantLoad: this.gaveUp });
    });
    on(["volumechange"], () => this.set({ muted: video.muted }));
    const left = () => this.begun && this.reporter?.report("hidden", this.where());
    document.addEventListener("visibilitychange", () => {
      if (document.hidden) left();
      else if (this.askWhenShown) void this.number();
    }, { signal });
    window.addEventListener("pagehide", left, { signal });
    window.addEventListener("online", () => this.gaveUp && this.tryAgain(), { signal });
    void this.open();
  }

  /** The page goes elsewhere: the last position is sent even so. */
  close() {
    if (this.begun) this.reporter?.report("hidden", this.where());
    this.reporter?.stopped();
    this.gone.abort();
    clearTimeout(this.tryOn);
    clearTimeout(this.askAgain);
    this.hls?.destroy();
  }

  // ── What somebody does ──

  toggle = () => {
    if (this.video.paused) this.play();
    else this.video.pause();
  };

  jump = (seconds: number) => {
    const to = Math.min(Math.max(0, seconds), this.state.watch?.lengthSeconds ?? 0);
    this.begun = true;
    if (!this.there) this.beginsAt = to;
    if (!this.there && this.hls?.levels.length) this.beginAnew();
    else this.video.currentTime = to;
    // Drawn at once: a slider that still shows the old place would be moved back to it by its own second event.
    this.set({ time: this.where() });
  };

  /** From where it is now, not from what was drawn last: keys come faster than that. */
  jumpBy = (seconds: number) => this.jump(this.where() + seconds);

  startOver = () => {
    this.jump(0);
    this.set({ pickedUpAt: null, offered: null });
    this.play();
  };

  pickUp = () => {
    const at = this.state.offered;
    if (at === null) return;
    this.jump(at);
    this.set({ offered: null });
    this.play();
  };

  mute = () => {
    this.video.muted = !this.video.muted;
  };

  choose = (choice: Choice) => {
    this.set({ choice });
    if (this.hls?.levels.length) this.hls.nextLevel = this.level(choice);
  };

  /** Another device took over; here it goes on where that one is by now, as a new viewing. */
  goOnHere = async () => {
    if (!this.state.superseded || this.state.goingOn) return;
    this.set({ goingOn: true, goOnError: null });
    try {
      const answer = await this.client.post<Viewing>(`${this.path}/viewings`);
      if (this.gone.signal.aborted) return;
      this.viewing(answer);
      this.set({ superseded: null, notSaved: false, pickedUpAt: answer.startAt > 0 ? answer.startAt : null, offered: null });
      this.jump(answer.startAt);
      this.play();
    } catch (e) {
      this.set({ goOnError: e });
    } finally {
      this.set({ goingOn: false });
    }
  };

  tryAgain = () => {
    this.gaveUp = false;
    this.failingSince = null;
    clearTimeout(this.tryOn);
    this.fromHere();
    this.set({ cantLoad: false, openError: null });
    this.hls?.destroy();
    this.hls = this.player();
    this.play();
    void this.load();
  };

  // ── Opening ──

  private async open() {
    if (!Hls.isSupported()) return this.set({ unsupported: true });
    // The player is there at once, with the click that opened the page still fresh; what to play follows.
    this.hls = this.player();
    this.hls.once(Events.MEDIA_ATTACHED, () => this.play());
    await Promise.race([this.number(), new Promise((r) => setTimeout(r, PATIENCE_MS))]);
    if (!this.gone.signal.aborted) await this.load();
  }

  private player(): Hls {
    const hls = new Hls(hlsConfig(() => this.address));
    hls.on(Events.MANIFEST_PARSED, () => {
      if (this.state.choice !== "auto") hls.loadLevel = this.level(this.state.choice);
      hls.startLoad(this.beginsAt);
    });
    hls.on(Events.FRAG_LOADED, (_, data) => this.arrived(data));
    hls.on(Events.ERROR, (_, data) => this.failed(hls, data));
    hls.attachMedia(this.video);
    return hls;
  }

  private async load() {
    this.told = true;
    const address = () => this.client.get<Watch>(`${this.path}/watch`);
    try {
      const watch = await address();
      if (this.gone.signal.aborted) return;
      this.address = new WatchAddress(watch.playlistUrl, async () => (await address()).playlistUrl);
      this.set({ watch });
      this.hls!.loadSource(watch.playlistUrl);
    } catch (e) {
      const missing = e instanceof ApiError && e.status === 404;
      this.set({ missing, cantLoad: !missing, openError: e });
    }
  }

  /**
   * Somebody jumps before the first picture. hls.js has been told where to begin and is on its way there; told again (startLoad), its sound
   * mixes the piece it was waiting with into the new one and never goes on (1.7.5). So a new player begins at the new place.
   */
  private beginAnew() {
    const playing = !this.video.paused;
    this.hls!.destroy();
    this.hls = this.player();
    this.hls.loadSource(this.state.watch!.playlistUrl);
    if (playing) this.play();
  }

  private play() {
    this.video.play().catch((e: unknown) => {
      if (e instanceof DOMException && e.name === "NotAllowedError" && !this.gone.signal.aborted) this.set({ needsClick: true, playing: false });
    });
  }

  private level(choice: Choice): number {
    const quality = this.state.watch?.qualities.find((q) => q.name === choice);
    return quality ? (this.hls?.levels.findIndex((l) => l.width === quality.width && l.height === quality.height) ?? -1) : -1;
  }

  // ── The viewing's number ──

  private async number() {
    this.askWhenShown = false;
    try {
      const answer = await this.client.post<Viewing>(`${this.path}/viewings`);
      if (this.gone.signal.aborted) return;
      // Once the player has been told where to begin, it isn't moved about any more.
      if (this.told) this.set({ offered: answer.startAt > 0 ? answer.startAt : null });
      else if (answer.startAt > 0 && !this.begun) {
        this.beginsAt = answer.startAt;
        this.set({ pickedUpAt: answer.startAt, time: answer.startAt });
      }
      this.set({ notSaved: false });
      this.viewing(answer);
    } catch (e) {
      if (this.gone.signal.aborted || (e instanceof ApiError && (e.dropped || e.status === 404))) return;
      this.set({ notSaved: true });
      this.askAgain = setTimeout(() => (document.hidden ? (this.askWhenShown = true) : void this.number()), ASK_AGAIN_MS);
    }
  }

  private viewing({ viewing, facts }: Viewing) {
    this.reporter?.stopped();
    this.fact("position", facts.at(-1));
    const reporter = new Reporter(
      viewing,
      async (report, keepalive) => {
        const heard = await this.client.put<Heard>(`${this.path}/position`, report, { keepalive });
        if (!this.gone.signal.aborted) this.fact("position", heard.facts.at(-1));
        return heard;
      },
      (saving) => {
        if (this.reporter !== reporter || this.gone.signal.aborted) return;
        this.set({ notSaved: saving.failing, superseded: saving.superseded });
        if (saving.superseded) this.video.pause();
      },
    );
    this.reporter = reporter;
    if (this.begun && !this.video.paused) reporter.playing(this.where);
  }

  private where = () => {
    const time = this.video.currentTime;
    return this.there || Math.abs(time - this.beginsAt) < 0.5 ? time : this.beginsAt;
  };

  /** The player is about to lose its place, and gets it back. */
  private fromHere() {
    this.beginsAt = this.where();
    this.there = false;
    this.reporter?.stopped();
  }

  // ── What arrives, and what doesn't ──

  private arrived({ frag, networkDetails }: FragLoadedData) {
    this.gaveUp = false;
    this.failingSince = null;
    clearTimeout(this.tryOn);
    if (frag.type !== "main") return;
    const from = networkDetails instanceof XMLHttpRequest ? networkDetails.getResponseHeader("X-Cache-Status") : null;
    const level = this.hls?.levels[frag.level];
    const quality = this.named(level?.width ?? 0, level?.height ?? 0);
    const measured = this.hls?.bandwidthEstimate;
    this.fact("edge", { key: "edge", text: `piece ${Number(frag.sn) + 1} came from the edge${from ? ` (${from})` : ""}; ${quality ?? "?"}${measured && Number.isFinite(measured) ? `, ${megabits(measured)} measured` : ""}` });
  }

  private failed(hls: Hls, data: ErrorData) {
    if (hls !== this.hls || this.gone.signal.aborted) return;
    // A fixed quality that can't be had: hls.js has gone on by itself, so the page says so.
    if (this.state.choice !== "auto" && hls.levels.length && hls.autoLevelEnabled) this.set({ choice: "auto" });
    if (data.type === ErrorTypes.NETWORK_ERROR) {
      // hls.js tries the other qualities as well, which takes a while: with nothing left to play the page doesn't keep quiet for so long.
      this.failingSince ??= performance.now();
      this.follow();
      if (this.state.ahead < 0.5 && performance.now() - this.failingSince > SAY_SO_MS) this.set({ cantLoad: true });
    }
    if (!data.fatal) return;
    if (data.type === ErrorTypes.MEDIA_ERROR && !this.recovered) {
      this.recovered = true;
      const playing = !this.video.paused;
      this.fromHere();
      hls.recoverMediaError();
      if (playing) this.play();
      return;
    }
    this.gaveUp = true;
    this.follow();
    if (data.type === ErrorTypes.NETWORK_ERROR && this.state.ahead > 1) {
      // Plays what it has, and goes on trying for as long as that lasts.
      clearTimeout(this.tryOn);
      this.tryOn = setTimeout(() => hls === this.hls && hls.startLoad(this.where()), TRY_ON_MS);
    } else this.set({ cantLoad: true });
  }

  private named(width: number, height: number): QualityName | null {
    return this.state.watch?.qualities.find((q: Quality) => q.width === width && q.height === height)?.name ?? null;
  }

  private fact(which: string, fact: Fact | undefined) {
    if (!fact) return;
    this.factsBy = { ...this.factsBy, [which]: fact };
    this.set({ facts: Object.values(this.factsBy) });
  }

  /** The clip's clock, what is ahead of it, and what the picture on the screen is. */
  private follow(jumped = false) {
    const { currentTime: time, buffered, videoWidth, videoHeight } = this.video;
    let ahead = 0;
    for (let i = 0; i < buffered.length; i++) if (buffered.start(i) <= time + 0.1 && buffered.end(i) > time) ahead = buffered.end(i) - time;
    this.set({ time: this.where(), ahead, shown: shownUntil(this.state.shown, time, this.named(videoWidth, videoHeight), jumped) });
  }

  private set(change: Partial<ScreeningState>) {
    if (this.gone.signal.aborted) return;
    this.state = { ...this.state, ...change };
    this.changed(this.state);
  }
}
