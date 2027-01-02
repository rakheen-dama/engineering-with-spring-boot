import { expect, type BrowserContext, type Locator } from "@playwright/test";
import { by } from "./wait.ts";

// What was on the screen at every moment, not only when a test looked: each page writes down, from before its first script, which posts its feed shows.

export interface Shown {
  id: string;
  author: string;
}
/** From `at` until the next one. `posts` is null while the page shows no feed. */
export interface Look {
  at: number;
  posts: Shown[] | null;
}

/** Runs in the page before anything else. */
function writePostsDown() {
  let last = "";
  const look = () => {
    const feed = document.querySelector('[data-testid="feed"]');
    const posts = feed && [...feed.querySelectorAll<HTMLElement>('[data-testid^="post-"]')]
      .filter((e) => /^post-[0-9a-f]{8}-/.test(e.dataset.testid!) && e.checkVisibility()).map((e) => ({ id: e.dataset.testid!.slice(5), author: e.dataset.author ?? "" }));
    const now = JSON.stringify(posts);
    if (now === last) return;
    last = now;
    (window as any).qaShown(Date.now(), posts);
  };
  new MutationObserver(look).observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ["data-testid", "data-author", "class", "style", "hidden"] });
}

export class History {
  readonly looks: Look[] = [];

  static async of(context: BrowserContext): Promise<History> {
    const history = new History();
    await context.exposeBinding("qaShown", (_, at: number, posts: Shown[] | null) => void history.looks.push({ at, posts }));
    await context.addInitScript(writePostsDown);
    return history;
  }

  /** What the feed showed since a moment, what it showed at that moment included. */
  since(from: number): Look[] {
    const first = this.looks.findLastIndex((l) => l.at <= from);
    return this.looks.slice(Math.max(0, first)).filter((l) => l.posts);
  }
  /** When somebody's posts were on the screen since a moment; empty if never. */
  of = (author: string, from: number) => this.since(from).filter((l) => l.posts!.some((p) => p.author === author));
  /** What went wrong in the order: a post that was there twice, or stood above a newer one. Ids begin with their time. */
  disorder(from: number): string[] {
    return this.since(from).flatMap(({ posts }) => {
      const ids = posts!.map((p) => p.id);
      const twice = ids.filter((id, i) => ids.indexOf(id) !== i);
      const wrong = ids.filter((id, i) => i > 0 && id > ids[i - 1]);
      return [...twice.map((id) => `${id} is there twice`), ...wrong.map((id) => `${id} stands below an older one`)];
    });
  }
  /** Every post the feed showed since a moment, newest first. */
  everything = (from: number): string[] => [...new Set(this.since(from).flatMap((l) => l.posts!.map((p) => p.id)))].sort().reverse();
}

export interface Playing {
  time: number;
  length: number;
  paused: boolean;
  pictures: number;
  width: number;
  height: number;
  played: [number, number][];
}
/** What the video element itself says. */
export const playing = (video: Locator): Promise<Playing> =>
  video.evaluate((v: HTMLVideoElement) => {
    const { totalVideoFrames, droppedVideoFrames } = v.getVideoPlaybackQuality(); // the first counts the dropped ones, too
    return {
      time: v.currentTime, length: v.duration, paused: v.paused, pictures: totalVideoFrames - droppedVideoFrames, width: v.videoWidth, height: v.videoHeight,
      played: Array.from({ length: v.played.length }, (_, i) => [v.played.start(i), v.played.end(i)] as [number, number]),
    };
  });

/** It plays: by then its clock and the number of pictures it has shown have both gone on, by a second's worth. */
export async function plays(video: Locator, deadline: number, what: string): Promise<Playing> {
  const before = await by(deadline, `${what}: it begins`, async () => {
    const now = await playing(video);
    return !now.paused && now.pictures > 0 && now.width > 0 && now;
  }, 50);
  return by(deadline, `${what}: the picture moves`, async () => {
    const now = await playing(video);
    return now.time >= before.time + 1 && now.pictures >= before.pictures + 10 && now;
  }, 50);
}
/** Plays on to the end, in one go and with every picture. A feed's video may begin again by itself then. */
export async function playsToItsEnd(video: Locator, seconds: number, what: string) {
  const { time, length } = await playing(video);
  expect(Math.abs(length - seconds), `${what}: it is ${seconds} s long, not ${length}`).toBeLessThanOrEqual(0.5);
  const end = await by(Date.now() + (length - time + 20) * 1000, `${what}: it is played to its end`, async () => {
    const now = await playing(video);
    return now.played.some(([, to]) => to >= length - 0.3) && now;
  });
  expect(end.played.length, `${what}: in one go`).toBe(1);
  expect(end.played[0][0], `${what}: from its beginning`).toBeLessThanOrEqual(0.3);
  expect(end.pictures, `${what}: with all its pictures, 25 a second`).toBeGreaterThanOrEqual(seconds * 25 * 0.9);
}
