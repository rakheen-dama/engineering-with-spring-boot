/** Where a video is, from the top of the window. */
export interface Seen { top: number; bottom: number }
export interface Actor {
  where(): Seen;
  play(): void;
  pause(): void;
  /** Gives its player back: the memory, and the connections. */
  release(): void;
}

/** Players at the same time: each holds seconds of decoded and undecoded video. */
export const MOST_ALIVE = 3;
/** So much of it, or of the window, has to be in view. */
const ENOUGH = 0.6;

/** Which video of the page plays: one at a time, from the top, while it is in view. With `autoplay` off only what somebody starts. */
export class Stage {
  private readonly actors = new Map<string, Actor>();
  private readonly window: () => Seen;
  private autoplay: boolean;
  private hidden = false;
  private playing: string | null = null;
  /** Those that have a player, the last one to play at the end. */
  private alive: string[] = [];
  /** Stopped by somebody, or at their end, and not out of view since. */
  private readonly paused = new Set<string>();
  private readonly ended = new Set<string>();
  private wanted: string | null = null;

  /** `window`: the part of the window that no bar covers. */
  constructor(window: () => Seen, autoplay: boolean) {
    this.window = window;
    this.autoplay = autoplay;
  }

  enter(id: string, actor: Actor): () => void {
    this.actors.set(id, actor);
    return () => {
      if (this.actors.get(id) !== actor) return;
      if (this.playing === id) this.playing = null;
      if (this.wanted === id) this.wanted = null;
      this.paused.delete(id);
      this.ended.delete(id);
      this.alive = this.alive.filter((a) => a !== id);
      this.actors.delete(id);
      actor.release();
    };
  }

  /** Somebody pressed play or pause. */
  byHand(id: string, play: boolean) {
    if (play) {
      this.paused.delete(id);
      this.ended.delete(id);
      this.wanted = id;
    } else {
      this.paused.add(id);
      if (this.wanted === id) this.wanted = null;
    }
    this.look();
  }

  /** It has come to its end: it doesn't begin again by itself, and the next one in view may. */
  over(id: string) {
    this.ended.add(id);
    if (this.wanted === id) this.wanted = null;
    this.look();
  }

  hide(hidden: boolean) {
    this.hidden = hidden;
    this.look();
  }

  let(autoplay: boolean) {
    this.autoplay = autoplay;
    this.look();
  }

  /** After scrolling, or whenever something may have moved. */
  look() {
    const view = this.window();
    const height = view.bottom - view.top;
    const middle = (view.top + view.bottom) / 2;
    const places = [...this.actors].map(([id, actor]) => {
      const { top, bottom } = actor.where();
      const inView = Math.max(0, Math.min(bottom, view.bottom) - Math.max(top, view.top));
      const size = bottom - top;
      return { id, top, share: size > 0 ? Math.max(inView / size, inView / height) : 0, away: Math.abs((top + bottom) / 2 - middle) };
    });
    for (const { id, share } of places) if (share === 0) {
      this.paused.delete(id);
      this.ended.delete(id);
      if (this.wanted === id) this.wanted = null;
    }
    // Whoever stopped one doesn't want its neighbour to begin instead.
    const quiet = places.some(({ id, share }) => share >= ENOUGH && this.paused.has(id));
    const may = places.filter(({ id, share }) => !this.hidden && share >= ENOUGH && !this.ended.has(id) && (id === this.wanted || (this.autoplay && !quiet)));
    const next = may.find((p) => p.id === this.wanted) ?? may.find((p) => p.id === this.playing) ?? may.sort((a, b) => a.top - b.top)[0];
    this.turnTo(next?.id ?? null);
    const away = new Map(places.map((p) => [p.id, p.away]));
    while (this.alive.length > MOST_ALIVE) {
      const furthest = this.alive.filter((id) => id !== this.playing).reduce((a, b) => (away.get(b)! > away.get(a)! ? b : a));
      this.alive = this.alive.filter((id) => id !== furthest);
      this.actors.get(furthest)?.release();
    }
  }

  private turnTo(id: string | null) {
    if (id === this.playing) return;
    if (this.playing) this.actors.get(this.playing)?.pause();
    this.playing = id;
    if (!id) return;
    // Room first: there is never one more than allowed.
    this.alive = [...this.alive.filter((a) => a !== id), id];
    if (this.alive.length > MOST_ALIVE) this.actors.get(this.alive.shift()!)?.release();
    this.actors.get(id)!.play();
  }
}
