import type { Newest } from "../app/types.ts";

/** What the page has when it hears what is newest. */
export interface Known {
  /** Ids, newest first: of hidden authors too. */
  posts: string[];
  end: boolean;
  /** Its first page was. */
  partial: boolean;
  revision: number;
  atTop: boolean;
  hides: (author: string) => boolean;
}
export type Then = { do: "nothing" | "reload" | "say-changed" | "load-first-page" } | { do: "say-new"; count: number; more: boolean };

/** As many as `newest` tells of. */
const ALL = 20;

/** contracts/feeds.md, "Finding out that there is something new": the first of the three rules that applies. */
export function decide(page: Known, newest: Newest): Then {
  if (page.partial) return { do: "load-first-page" };
  if (newest.revision > page.revision) return { do: page.atTop || page.posts.length === 0 ? "reload" : "say-changed" };
  const has = new Set(page.posts);
  const oldest = page.posts.at(-1);
  const count = newest.items.filter(({ postId, authorId }) => !has.has(postId) && !page.hides(authorId) && (page.end || oldest === undefined || postId > oldest)).length;
  return count ? { do: "say-new", count, more: count >= ALL } : { do: "nothing" };
}
