import type { Fact, Post, PostsPage } from "../app/types.ts";
import { isDropped } from "./apiError.ts";

export interface PostsState { items: Post[]; cursor: string | null; total: number | null; facts: Fact[]; opened: boolean; loading: boolean; error: unknown }

/** One person's posts, newest first, page by page. Kept when their profile is left, so that going back finds it as it was. */
export class PostsOf {
  state: PostsState = { items: [], cursor: null, total: null, facts: [], opened: false, loading: false, error: null };
  private readonly page: (cursor: string | null, again: boolean) => Promise<PostsPage>;
  private readonly listeners = new Set<() => void>();

  constructor(page: (cursor: string | null, again: boolean) => Promise<PostsPage>) {
    this.page = page;
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  snapshot = () => this.state;

  /** The first page. What is there already stays below it, if nothing can be missing in between. */
  async look(again: boolean): Promise<void> {
    try {
      const { items, nextCursor, total, facts } = await this.page(null, again);
      const known = this.state.items;
      const joins = nextCursor === null || items.some((p) => p.id === known[0]?.id);
      const there = new Set(items.map((p) => p.id));
      this.set({ total, facts, opened: true, error: null, ...(joins && known.length ? { items: [...items, ...known.filter((p) => !there.has(p.id))] } : { items, cursor: nextCursor }) });
    } catch (error) {
      if (!isDropped(error)) this.set({ error });
    }
  }

  /** The next page, when the last tile comes near. After a failure only when somebody asks for it. */
  async more(pressed = false): Promise<void> {
    const { cursor, loading, error } = this.state;
    if (!cursor || loading || (error && !pressed)) return;
    this.set({ loading: true, error: null });
    try {
      const page = await this.page(cursor, false);
      if (this.state.cursor !== cursor) return this.set({ loading: false });
      this.set({ items: [...this.state.items, ...page.items], cursor: page.nextCursor, loading: false });
    } catch (e) {
      if (!isDropped(e)) this.set({ loading: false, error: e });
    }
  }

  private set(change: Partial<PostsState>) {
    this.state = { ...this.state, ...change };
    this.listeners.forEach((l) => l());
  }
}
