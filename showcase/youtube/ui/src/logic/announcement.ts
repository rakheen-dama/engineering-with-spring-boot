import type { Upload } from "../app/types.ts";
import { ApiError } from "./apiError.ts";

export interface Announced {
  title: string;
  summary: string;
  sizeBytes: number;
  fingerprint: string;
}

/**
 * Opens an upload once, however often it is asked for: every request for the same announcement carries the same key, so a lost
 * answer, the browser's own repeat and a second press all end at one upload. Other words or another file are another
 * announcement, and so is the same one after it was opened.
 */
export class Announcement {
  private key: { value: string; for: string } | null = null;
  private readonly post: (announced: Announced, key: string) => Promise<Upload>;
  private readonly fresh: () => string;

  constructor(post: (announced: Announced, key: string) => Promise<Upload>, fresh = () => crypto.randomUUID() as string) {
    this.post = post;
    this.fresh = fresh;
  }

  async open(announced: Announced): Promise<Upload> {
    const words = JSON.stringify([announced.title, announced.summary, announced.sizeBytes, announced.fingerprint]);
    const repeated = this.key?.for === words;
    if (!repeated) this.key = { value: this.fresh(), for: words };
    try {
      const upload = await this.post(announced, this.key!.value);
      this.key = null;
      return upload;
    } catch (e) {
      const code = e instanceof ApiError ? e.code : undefined;
      if (code === "upload-finished" || code === "not-found") this.key = null;
      // What the key had opened was discarded meanwhile, and now it is wanted after all.
      if (code === "not-found" && repeated) return this.open(announced);
      throw e;
    }
  }
}
