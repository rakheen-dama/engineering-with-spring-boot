import type { Fact, FeedPage, Newest, Post } from "../app/types.ts";
import { isDropped } from "./apiError.ts";
import { decide } from "./newest.ts";

/** What it needs from outside. */
export interface FeedPort {
  page(cursor: string | null, background: boolean): Promise<FeedPage>;
  newest(): Promise<Newest>;
  hides(author: string): boolean;
  /** Who of the hidden is followed again by now: what shows them, or null. */
  followedAgain(): Promise<(() => void) | null>;
  atTop(): boolean;
}

export type Notice = { kind: "new"; count: number; more: boolean } | { kind: "changed" };

export interface FeedState {
  /** Newest first; hidden authors' too, see `visible`. */
  posts: Post[];
  /** A first page has come. */
  opened: boolean;
  /** The first page was partial. */
  partial: boolean;
  /** A later page was partial: posts may be missing from after this one on. */
  gapAfter: string | null;
  source: FeedPage["source"] | null;
  revision: number;
  facts: Fact[];
  notice: Notice | null;
  /** The first page is on its way, because somebody wants it. */
  loading: boolean;
  /** Why the first page couldn't be had. */
  error: unknown;
  /** Several looks in a row had no answer. */
  away: boolean;
  /** Below the last post: there is more, it is on its way, it couldn't be had, nobody can tell (partial), or that was all. */
  tail: "more" | "loading" | "failed" | "missing" | "end";
}

const EMPTY: FeedState = { posts: [], opened: false, partial: false, gapAfter: null, source: null, revision: 0, facts: [], notice: null, loading: false, error: null, away: false, tail: "more" };
/** contracts/feeds.md: one or two are a hiccup. */
const AWAY_AFTER = 3;

/**
 * The feed of one person, as their page has it (contracts/feeds.md). Nothing moves by itself while somebody reads: what is new
 * waits behind a notice. Every question belongs to a round, and a first page begins a new one: an answer from an earlier
 * round is thrown away.
 */
export class Feed {
  state: FeedState = EMPTY;
  /** Where the next page begins. */
  private cursor: string | null = null;
  private round = 0;
  private unanswered = 0;
  private reloading: Promise<void> | null = null;
  private lastNewest: Newest | null = null;
  /** The revision has gone up since it was asked who of the hidden is followed again. */
  private due = false;
  private asking = false;
  private showAgain: (() => void) | null = null;
  private readonly port: FeedPort;
  private readonly listeners = new Set<() => void>();
  private shown: { posts: Post[]; of: Post[] } | null = null;

  constructor(port: FeedPort) {
    this.port = port;
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  snapshot = () => this.state;

  /** What is shown: without the authors who were unfollowed here. */
  visible(): Post[] {
    if (this.shown?.of !== this.state.posts) this.shown = { of: this.state.posts, posts: this.state.posts.filter((p) => !this.port.hides(p.authorId)) };
    return this.shown.posts;
  }

  /** Somebody was unfollowed, or followed again. */
  hidingChanged = () => {
    this.shown = null;
    const notice = this.state.notice?.kind === "new" && this.lastNewest ? this.noticeFor(this.lastNewest) : this.state.notice;
    this.set({ posts: [...this.state.posts], notice });
  };

  /** Every few seconds: is there something new? Before there is anything, and after an outage, that is the first page itself. */
  async look(): Promise<void> {
    const { opened, partial, error, loading } = this.state;
    if (loading) return;
    if (!opened || partial || error) return this.lookAtFirstPage();
    const round = this.round;
    let newest: Newest;
    try {
      newest = await this.port.newest();
      this.answered();
    } catch {
      return this.unheard(); // takes nothing off the page
    }
    if (round !== this.round) return;
    this.lastNewest = newest;
    const then = decide(this.known(), newest);
    if (then.do === "reload" || ((this.showAgain || (this.state.gapAfter && !newest.partial)) && this.port.atTop())) return this.lookAtFirstPage();
    if (this.due && !newest.partial) void this.askWhoIsBack();
    if (then.do === "say-changed" || this.showAgain || (this.state.gapAfter && !newest.partial)) return this.set({ notice: { kind: "changed" } });
    this.set({ notice: this.noticeFor(newest) });
  }

  /**
   * The first page again: what somebody wants who presses a notice. What is there stays until the answer comes, and pressing
   * again meanwhile asks nothing more.
   */
  reload(): Promise<void> {
    return (this.reloading ??= this.askAnew().finally(() => (this.reloading = null)));
  }

  private async askAnew(): Promise<void> {
    const round = ++this.round;
    this.set({ loading: true, error: null, tail: this.state.tail === "loading" ? "more" : this.state.tail });
    try {
      const page = await this.port.page(null, false);
      this.answered();
      if (round === this.round) this.begin(page);
    } catch (e) {
      if (round === this.round && !isDropped(e)) this.set({ loading: false, error: e });
    }
  }

  /** The next page, when the last post comes near. */
  async more(): Promise<void> {
    if (!this.state.opened || this.state.loading || this.state.tail !== "more") return;
    await this.next(this.cursor, (page) => [...this.state.posts, ...page.items]);
  }

  /** After a failure, or from where posts may be missing. */
  async tryAgain(): Promise<void> {
    const { tail, gapAfter, loading } = this.state;
    if (loading || tail === "loading") return;
    if (tail === "failed") {
      this.set({ tail: "more" });
      return this.more();
    }
    if (gapAfter === null) return this.reload();
    await this.next(gapAfter, (page) => [...this.state.posts.filter((p) => p.id >= gapAfter), ...page.items]);
  }

  private async next(cursor: string | null, join: (page: FeedPage) => Post[]) {
    const round = this.round;
    this.set({ tail: "loading" });
    try {
      const page = await this.port.page(cursor, false);
      this.answered();
      if (round !== this.round) return;
      const seen = new Set<string>();
      const posts = join(page).filter((p) => !seen.has(p.id) && seen.add(p.id));
      const earlier = this.state.gapAfter !== null && this.state.gapAfter !== cursor ? this.state.gapAfter : null;
      this.cursor = page.nextCursor ?? posts.at(-1)?.id ?? cursor;
      this.set({ posts, gapAfter: earlier ?? (page.partial ? cursor : null), facts: page.facts, source: page.source, tail: tailOf(page) });
    } catch (e) {
      if (round === this.round && !isDropped(e)) this.set({ tail: "failed" });
    }
  }

  /** The first page, without anybody having asked for it. Whether it may be shown depends on where the reader is when it comes. */
  private async lookAtFirstPage() {
    const round = this.round;
    if (!this.state.opened) this.set({ loading: true });
    let page: FeedPage;
    try {
      page = await this.port.page(null, this.state.opened);
      this.answered();
    } catch (e) {
      if (!isDropped(e)) this.unheard();
      if (round === this.round && !this.state.opened && !isDropped(e)) this.set({ loading: false, error: e });
      return;
    }
    if (round !== this.round) return;
    const { posts, error, partial, revision } = this.state;
    const stillPartial = partial && page.partial && !error;
    if (posts.length === 0 || (!stillPartial && this.port.atTop())) return this.begin(page);
    if (stillPartial) return;
    const changed = (partial && !page.partial) || page.revision > revision || this.state.gapAfter !== null;
    // After an outage: what it would have said all along.
    const newest = { items: page.items.map((p) => ({ postId: p.id, authorId: p.authorId })), revision: page.revision, partial: page.partial };
    if (!changed) this.lastNewest = newest;
    this.set({ error: null, notice: changed ? { kind: "changed" } : this.noticeFor(newest) });
  }

  /** contracts/feeds.md: hidden "until they are followed again", which may happen in another window or on a phone. */
  private async askWhoIsBack() {
    if (this.asking) return;
    this.asking = true;
    this.due = false;
    try {
      this.showAgain = await this.port.followedAgain();
    } catch {
      this.due = true;
    } finally {
      this.asking = false;
    }
    if (!this.showAgain) return;
    // Further down their posts would push away what somebody is reading: the next first page shows them.
    if (this.visible().length > 0 && !this.port.atTop()) this.set({ notice: { kind: "changed" } });
    else this.show();
  }

  private show() {
    const show = this.showAgain;
    this.showAgain = null;
    show?.();
  }

  private begin(page: FeedPage) {
    this.round++;
    this.show();
    if (page.revision > this.state.revision) this.due = true;
    this.lastNewest = null;
    this.cursor = page.nextCursor ?? page.items.at(-1)?.id ?? null;
    this.set({ posts: page.items, opened: true, partial: page.partial, gapAfter: null, source: page.source, revision: page.revision, facts: page.facts, notice: null, loading: false, error: null, tail: tailOf(page) });
    if (this.due && !page.partial) void this.askWhoIsBack();
  }

  private answered() {
    this.unanswered = 0;
    if (this.state.away) this.set({ away: false });
  }

  private unheard() {
    if (++this.unanswered >= AWAY_AFTER && !this.state.away) this.set({ away: true });
  }

  private known() {
    const { posts, tail, partial, revision } = this.state;
    return { posts: posts.map((p) => p.id), end: tail === "end", partial, revision, atTop: this.port.atTop(), hides: this.port.hides };
  }

  private noticeFor(newest: Newest): Notice | null {
    const then = decide(this.known(), newest);
    return then.do === "say-new" ? { kind: "new", count: then.count, more: then.more } : null;
  }

  private set(change: Partial<FeedState>) {
    this.state = { ...this.state, ...change };
    this.listeners.forEach((l) => l());
  }
}

/** Null is the end only when nothing is missing. */
const tailOf = ({ nextCursor, partial }: FeedPage): FeedState["tail"] => (nextCursor ? "more" : partial ? "missing" : "end");
