import type { Person } from "../app/types.ts";

/**
 * Whom this person follows, as far as the page has heard, and whose posts the feed leaves out: those of everybody who was
 * unfollowed here, from the moment it was answered until the page is loaded again or they are followed again
 * (contracts/feeds.md, "Following and unfollowing").
 */
export class Circle {
  private readonly people = new Map<string, Person>();
  private readonly hidden = new Set<string>();
  /** Unfollowed, and no answer came: if it turns out to have been done, they are hidden as well. */
  private readonly unsure = new Set<string>();
  /** When each was last followed or unfollowed here, counted in changes. */
  private readonly changedAt = new Map<string, number>();
  private changes = 0;
  private readonly listeners = new Set<() => void>();
  /** A new one whenever something changed. */
  version = 0;

  person = (id: string): Person | undefined => this.people.get(id);
  hides = (author: string): boolean => this.hidden.has(author);

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };

  /** Before asking about people: a ticket for the answer. */
  asking = (): number => this.changes;

  /** What a question answered. What was asked before somebody was followed or unfollowed here says nothing about them. */
  heard(people: Person[], ticket: number) {
    for (const p of people) {
      if ((this.changedAt.get(p.id) ?? 0) > ticket) continue;
      this.people.set(p.id, p);
      if (p.followedByMe) {
        this.hidden.delete(p.id);
        this.unsure.delete(p.id);
      } else if (this.unsure.delete(p.id)) this.hidden.add(p.id);
    }
    this.tell();
  }

  /**
   * Followed again somewhere else, perhaps: asks about everybody who is hidden. What comes back shows those again who are
   * followed by now, unless they were unfollowed here meanwhile; null: nobody is.
   */
  async followedAgain(ask: (id: string) => Promise<Person>): Promise<(() => void) | null> {
    const ticket = this.asking();
    const again = (await Promise.all([...this.hidden].map(ask))).filter((p) => p.followedByMe);
    return again.length ? () => this.heard(again, ticket) : null;
  }

  async change(id: string, follow: boolean, send: () => Promise<Person>): Promise<void> {
    try {
      const now = await send();
      this.changedAt.set(id, ++this.changes);
      this.people.set(id, now);
      this.unsure.delete(id);
      if (follow) this.hidden.delete(id);
      else this.hidden.add(id);
      this.tell();
    } catch (e) {
      this.changedAt.set(id, ++this.changes);
      if (!follow) this.unsure.add(id);
      throw e;
    }
  }

  private tell() {
    this.version++;
    this.listeners.forEach((l) => l());
  }
}
