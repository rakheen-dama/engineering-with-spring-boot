import type { Draft } from "../app/types.ts";

/** This person's drafts, as the page has heard of them: from a list whose index may be a moment behind, and one by one. */
export class DraftBook {
  private readonly drafts = new Map<string, { draft: Draft; heard: number; since: number; missed: number }>();
  private readonly discarded = new Set<string>();
  private heardings = 0;
  private sorted: Draft[] = [];
  private readonly listeners = new Set<() => void>();

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  /** Newest first. */
  all = (): Draft[] => this.sorted;
  asking = (): number => this.heardings;
  /** Since when it has been like this, by performance.now(). */
  since = (id: string): number => this.drafts.get(id)?.since ?? performance.now();

  /** Of two answers the higher version is right. */
  heard(draft: Draft) {
    this.take(draft);
    this.tell();
  }

  /** One that isn't listed is gone; but not if it was heard of after the question, nor the first time. */
  listed(drafts: Draft[], ticket: number) {
    drafts.forEach((d) => this.take(d));
    const there = new Set(drafts.map((d) => d.id));
    for (const [id, known] of this.drafts) {
      if (there.has(id)) known.missed = 0;
      else if (known.heard <= ticket && ++known.missed > 1) this.drafts.delete(id);
    }
    this.tell();
  }

  /** Discarded, or it isn't there any more. */
  gone(id: string) {
    this.discarded.add(id);
    this.drafts.delete(id);
    this.tell();
  }

  private take(draft: Draft) {
    const known = this.drafts.get(draft.id);
    if (this.discarded.has(draft.id)) return;
    const newer = !known || draft.version > known.draft.version;
    if (known && draft.version < known.draft.version) return;
    this.drafts.set(draft.id, { draft, heard: newer ? ++this.heardings : known.heard, since: newer ? performance.now() : known.since, missed: 0 });
  }

  private tell() {
    this.sorted = [...this.drafts.values()].map((k) => k.draft).sort((a, b) => b.createdAt.localeCompare(a.createdAt) || b.id.localeCompare(a.id));
    this.listeners.forEach((l) => l());
  }
}
