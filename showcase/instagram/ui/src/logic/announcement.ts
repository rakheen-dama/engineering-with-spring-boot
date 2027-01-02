import type { Draft, NewDraft } from "../app/types.ts";
import { ApiError } from "./apiError.ts";

/**
 * Announces a post once, however often it takes (gap 1): a press makes a key, and keeps it until an answer has come. So a lost
 * answer, the browser's own repeat and a second press all end at one draft. Another file, kind or caption is another post.
 */
export class Announcement {
  private key: { value: string; for: string } | null = null;
  private readonly post: (announced: NewDraft, key: string) => Promise<Draft>;
  private readonly fresh: () => string;

  constructor(post: (announced: NewDraft, key: string) => Promise<Draft>, fresh = () => crypto.randomUUID() as string) {
    this.post = post;
    this.fresh = fresh;
  }

  /**
   * `begin` takes the draft over; `repeated`: it may have been there already, with some of its parts. Until that has gone well
   * the key stays: another press goes on with the same draft.
   */
  async open(announced: NewDraft, begin: (draft: Draft, repeated: boolean) => Promise<void>): Promise<void> {
    const words = JSON.stringify([announced.kind, announced.caption, announced.sizeBytes, announced.fingerprint]);
    const repeated = this.key?.for === words;
    if (!repeated) this.key = { value: this.fresh(), for: words };
    try {
      await begin(await this.post(announced, this.key!.value), repeated);
      this.key = null;
    } catch (e) {
      // An outage is no answer: the draft may be there.
      if (e instanceof ApiError && e.maybeLater) throw e;
      this.key = null;
      // What the key had made was discarded meanwhile, and now it is wanted after all.
      if (repeated && e instanceof ApiError && e.code === "not-found") return this.open(announced, begin);
      throw e;
    }
  }
}
