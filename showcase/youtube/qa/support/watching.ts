import { expect, type Locator, type Page } from "@playwright/test";
import { by, within } from "./wait";

// What the video element itself says: its events, its clock, what it has ahead. Every page writes the events down from
// before its first script, so nothing depends on the moment a test looks.

export interface PlayerEvent {
  type: string;
  at: number; // ms since 1970, by the browser
  time: number; // the clip's clock
  ahead: number; // seconds buffered beyond it
}
export interface Now {
  at: number;
  time: number;
  ahead: number;
  length: number;
  paused: boolean;
  ended: boolean;
  width: number;
  height: number;
  pictures: number;
  soundBytes: number;
  muted: boolean;
  played: [number, number][];
}
/** A stretch of the clip by the pictures that really reached the screen: how large they were. */
export interface Pictures {
  width: number;
  height: number;
  from: number;
  to: number;
}

/** Runs in the page before anything else. */
export function writeDown() {
  const w = window as any;
  const ahead = (v: HTMLVideoElement) => {
    for (let i = 0; i < v.buffered.length; i++)
      if (v.buffered.start(i) <= v.currentTime + 0.1 && v.buffered.end(i) >= v.currentTime) return v.buffered.end(i) - v.currentTime;
    return 0;
  };
  w.qaEvents = [] as PlayerEvent[];
  w.qaNow = (v: HTMLVideoElement) => ({
    at: performance.timeOrigin + performance.now(), time: v.currentTime, ahead: ahead(v), length: v.duration, paused: v.paused, ended: v.ended,
    width: v.videoWidth, height: v.videoHeight, pictures: v.getVideoPlaybackQuality().totalVideoFrames, soundBytes: (v as any).webkitAudioDecodedByteCount,
    muted: v.muted || v.volume === 0, played: Array.from({ length: v.played.length }, (_, i) => [v.played.start(i), v.played.end(i)]),
  });
  for (const type of ["loadstart", "loadeddata", "play", "playing", "pause", "waiting", "seeking", "seeked", "ended", "error"])
    document.addEventListener(type, (e) => {
      const v = e.target;
      if (v instanceof HTMLVideoElement) w.qaEvents.push({ type, at: performance.timeOrigin + performance.now(), time: v.currentTime, ahead: ahead(v) });
    }, true); // media events don't bubble, but they can be caught on the way down

  // Every picture as it is shown, from the browser itself and not from what the page makes of it.
  w.qaPictures = [] as Pictures[];
  const followed = new WeakSet<HTMLVideoElement>();
  document.addEventListener("loadedmetadata", (e) => {
    const v = e.target;
    if (!(v instanceof HTMLVideoElement) || followed.has(v)) return;
    followed.add(v);
    const shown = (_: number, { mediaTime, width, height }: VideoFrameCallbackMetadata) => {
      const last = w.qaPictures.at(-1);
      if (last && last.width === width && last.height === height && mediaTime >= last.to && mediaTime - last.to < 1) last.to = mediaTime;
      else w.qaPictures.push({ width, height, from: mediaTime, to: mediaTime });
      v.requestVideoFrameCallback(shown);
    };
    v.requestVideoFrameCallback(shown);
  }, true);
}

export class Player {
  constructor(readonly page: Page, readonly video: Locator) {}

  now = (): Promise<Now> => this.video.evaluate((v) => (window as any).qaNow(v));
  events = (): Promise<PlayerEvent[]> => this.page.evaluate(() => (window as any).qaEvents);
  /** What was on the screen, in the order it was shown. */
  pictures = (): Promise<Pictures[]> => this.page.evaluate(() => (window as any).qaPictures);
  /** Hand it to stalls() to count from here. */
  mark = async () => (await this.events()).length;

  /** `waiting` after the first picture; with a mark, only those since then. */
  async stalls(since = 0): Promise<PlayerEvent[]> {
    const all = await this.events();
    const first = all.findIndex((e) => e.type === "loadeddata");
    return first < 0 ? [] : all.slice(Math.max(first, since)).filter((e) => e.type === "waiting");
  }

  async expectNoStalls(what: string, since = 0) {
    expect((await this.stalls(since)).map((e) => `at ${e.time.toFixed(1)} s`), `no stalls: ${what}`).toEqual([]);
  }

  /** The picture moves: the clip's clock and the number of pictures shown both go on. */
  async expectRunning(deadline: number) {
    const before = await by(deadline, "the player has a picture", async () => {
      const now = await this.now();
      return now.pictures > 0 && !now.paused && now;
    }, 50);
    return by(deadline, "the picture moves", async () => {
      const now = await this.now();
      return now.time > before.time && now.pictures > before.pictures && now;
    }, 50);
  }

  /** Where a clip that was just opened began to play. `since`: a mark from before it was opened. */
  async startedAt(since: number, deadline: number): Promise<number> {
    const started = await by(deadline, "the clip plays", async () => (await this.events()).slice(since).find((e) => e.type === "playing"), 50);
    return started.time;
  }

  /** The way somebody does it: a click in the middle of the picture. */
  async press(wanted: "play" | "pause") {
    const is = async () => (await this.now()).paused === (wanted === "pause");
    for (let tries = 0; tries < 3 && !(await is()); tries++) {
      await this.click();
      await within(2, `the player ${wanted}s`, is, 50).catch(() => {});
    }
    expect(await is(), `after a click on the picture the clip should ${wanted}`).toBe(true);
  }

  /**
   * On the page's own timeline, with the mouse: pressed where the hand is, dragged, and let go at that second. Returns once the
   * picture of that moment is shown. ASSUMED: the player has one slider, as long as the clip.
   */
  async jump(seconds: number) {
    const since = await this.mark();
    const slider = this.page.getByRole("slider");
    await slider.scrollIntoViewIfNeeded();
    const box = (await slider.boundingBox())!;
    const { time, length } = await this.now();
    const [x, y] = [(s: number) => box.x + (box.width * s) / length, box.y + box.height / 2];
    await this.page.mouse.move(x(time), y);
    await this.page.mouse.down();
    await this.page.mouse.move(x(seconds), y, { steps: 5 });
    await this.page.mouse.up();
    const there = await within(10, `the player has jumped to ${seconds} s`, async () => (await this.events()).slice(since).filter((e) => e.type === "seeked").at(-1), 50);
    expect(Math.abs(there.time - seconds), `let go at ${seconds} s on the timeline, the clip went to ${there.time.toFixed(1)} s`).toBeLessThan(1.5);
  }

  /** Until the clip's own clock shows this. */
  async reaches(seconds: number, deadline: number) {
    return by(deadline, `the clip is at ${seconds.toFixed(1)} s`, async () => {
      const now = await this.now();
      return now.time >= seconds && now;
    }, 50);
  }

  /** So many more seconds of the clip. The allowance is for a slow laptop; stalls are counted, not forgiven by it. */
  async watch(seconds: number, allowance = 15) {
    const from = await this.now();
    if (from.paused) throw new Error("the clip isn't playing");
    return this.reaches(from.time + seconds, Date.now() + (seconds + allowance) * 1000);
  }

  /** Plays on to the end; afterwards every second of the clip since `from` has really been played. */
  async toTheEnd(from = 0, allowance = 20) {
    const { time, length } = await this.now();
    const end = await by(Date.now() + (length - time + allowance) * 1000, "the clip is at its end", async () => {
      const now = await this.now();
      return now.ended && now;
    });
    expect(end.played.length, "played in one go").toBe(1);
    expect(end.played[0][0], "from its beginning").toBeLessThanOrEqual(from + 0.1);
    expect(end.played[0][1]).toBeGreaterThanOrEqual(end.length - 0.2);
    return end;
  }

  /** What comes out of the player: how loud (0 to 1) and at which pitch. Listens beside the speakers, for a moment. */
  sound = (): Promise<{ loudness: number; pitch: number }> =>
    this.video.evaluate(async (v: any) => {
      const audio = new AudioContext();
      try {
        await audio.resume();
        const ear = new AnalyserNode(audio, { fftSize: 16384, smoothingTimeConstant: 0 });
        audio.createMediaStreamSource(v.captureStream()).connect(ear);
        const [wave, spectrum] = [new Float32Array(ear.fftSize), new Float32Array(ear.frequencyBinCount)];
        const until = performance.now() + 5000;
        let loudness = 0;
        // The whole window must have filled with sound before its pitch means anything.
        while (performance.now() < until) {
          await new Promise((r) => requestAnimationFrame(r));
          ear.getFloatTimeDomainData(wave);
          loudness = Math.sqrt(wave.reduce((s, x) => s + x * x, 0) / wave.length);
          if (wave[0] !== 0 && wave.slice(0, 2000).some((x) => Math.abs(x) > 0.01)) break;
        }
        ear.getFloatFrequencyData(spectrum);
        return { loudness, pitch: (spectrum.indexOf(Math.max(...spectrum)) * audio.sampleRate) / ear.fftSize };
      } finally {
        await audio.close();
      }
    });

  /** A single click there, whatever comes of it. */
  async click() {
    const box = (await this.video.boundingBox())!;
    await this.page.mouse.click(box.x + box.width / 2, box.y + box.height / 2);
  }

  /** The player as the page shows it: how bright the middle of each of its edges is, 0 to 255. */
  async edgesOnThePage(): Promise<{ top: number; bottom: number; left: number; right: number }> {
    const shown = (await this.video.screenshot({ animations: "disabled" })).toString("base64");
    return this.page.evaluate(async (png) => {
      const picture = await createImageBitmap(new Blob([Uint8Array.from(atob(png), (c) => c.charCodeAt(0))], { type: "image/png" }));
      const [w, h] = [picture.width, picture.height];
      const c = new OffscreenCanvas(w, h).getContext("2d")!;
      c.drawImage(picture, 0, 0);
      const brightness = (x: number, y: number, width: number, height: number) => {
        const d = c.getImageData(x, y, width, height).data;
        let sum = 0;
        for (let i = 0; i < d.length; i += 4) sum += (d[i] + d[i + 1] + d[i + 2]) / 3;
        return Math.round(sum / (d.length / 4));
      };
      const [third, sixth] = [Math.round(w / 3), Math.round(h / 6)];
      return { top: brightness(third, 2, third, 3), bottom: brightness(third, h - 5, third, 3), left: brightness(2, 2 * sixth, 3, sixth), right: brightness(w - 5, 2 * sixth, 3, sixth) };
    }, shown);
  }

  /** The picture itself, not the page around it: how bright its four edges are, 0 to 255. */
  edges = (): Promise<{ top: number; bottom: number; left: number; right: number }> =>
    this.video.evaluate((v: HTMLVideoElement) => {
      const canvas = new OffscreenCanvas(v.videoWidth, v.videoHeight);
      const c = canvas.getContext("2d", { willReadFrequently: true })!;
      c.drawImage(v, 0, 0);
      const brightness = (x: number, y: number, w: number, h: number) => {
        const d = c.getImageData(x, y, w, h).data;
        let sum = 0;
        for (let i = 0; i < d.length; i += 4) sum += (d[i] + d[i + 1] + d[i + 2]) / 3;
        return Math.round(sum / (d.length / 4));
      };
      const [w, h, t] = [canvas.width, canvas.height, 4];
      return { top: brightness(0, 0, w, t), bottom: brightness(0, h - t, w, t), left: brightness(0, 0, t, h), right: brightness(w - t, 0, t, h) };
    });
}
