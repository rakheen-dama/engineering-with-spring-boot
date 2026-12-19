import type { CDPSession, Page } from "@playwright/test";
import { DOOR_URL, EDGE_URL } from "./env";

// What one page asks the edge and the upload door, as Chrome itself saw it and by Chrome's clock, and the bandwidth it gets.
// Addresses are permissions: only the clip, the file and the part are kept.

export interface Asked {
  at: number; // ms, when it was asked for
  to: "edge" | "door";
  method: string;
  clip: string;
  file: string; // "720p/00003.m4s"; empty at the door
  part: number; // 0 at the edge
  status?: number;
  cache?: string;
  answeredAt?: number;
  bytes: number; // sent in the request's body
}

/** A piece of the picture: its quality and its place in the clip. Playlists, the sound and init.mp4 aren't pieces. */
export function pieceOf(file: string): { quality: string; index: number } | null {
  const found = /^(\d{3}p)\/(\d{5})\.m4s$/.exec(file);
  return found && { quality: found[1], index: Number(found[2]) };
}
/** Anything that is played: pieces and the sound's. */
export const isMedia = (file: string) => /^(\d{3}p|sound)\/\d{5}\.m4s$/.test(file);

export class Traffic {
  readonly asked: Asked[] = [];
  private readonly byId = new Map<string, Asked>();

  private constructor(private readonly cdp: CDPSession) {}

  static async of(page: Page): Promise<Traffic> {
    const traffic = new Traffic(await page.context().newCDPSession(page));
    await traffic.listen();
    return traffic;
  }

  private async listen() {
    this.cdp.on("Network.requestWillBeSent", ({ requestId, wallTime, request }) => {
      const url = new URL(request.url);
      const base = { at: wallTime * 1000, method: request.method, file: "", part: 0, bytes: 0 };
      const watching = url.origin === EDGE_URL && /^\/v\/[^/]+\/\d+\/([0-9a-f-]{36})\/(.+)$/.exec(url.pathname);
      const door = url.origin === DOOR_URL && /\/uploads\/([0-9a-f-]{36})$/.exec(url.pathname);
      if (watching) this.keep(requestId, { ...base, to: "edge", clip: watching[1], file: watching[2] });
      else if (door) this.keep(requestId, { ...base, to: "door", clip: door[1], part: Number(url.searchParams.get("partNumber")) });
    });
    this.cdp.on("Network.requestWillBeSentExtraInfo", ({ requestId, headers }) => this.later(requestId, (a) => (a.bytes = Number(header(headers, "content-length") ?? 0))));
    this.cdp.on("Network.responseReceived", ({ requestId, response }) =>
      this.later(requestId, (a) => Object.assign(a, { status: response.status, cache: header(response.headers, "x-cache-status"), answeredAt: Date.now() })));
    await this.cdp.send("Network.enable");
  }

  private keep(id: string, asked: Asked) {
    this.byId.set(id, asked);
    this.asked.push(asked);
  }

  private later(id: string, change: (asked: Asked) => void) {
    const asked = this.byId.get(id);
    if (asked) change(asked);
  }

  /** Both ways, in Mbit/s; null: no limit. */
  async limit(mbit: number | null) {
    const bytes = mbit === null ? -1 : (mbit * 1e6) / 8;
    await this.cdp.send("Network.emulateNetworkConditions", { offline: false, latency: 0, downloadThroughput: bytes, uploadThroughput: bytes });
  }

  /** Pieces of a clip by when they were asked for the first time, whatever became of it. */
  pieces(clip: string) {
    const seen = new Set<string>();
    return this.asked.flatMap((a) => {
      const piece = a.to === "edge" && a.clip === clip && a.method === "GET" ? pieceOf(a.file) : null;
      if (!piece || seen.has(a.file)) return [];
      seen.add(a.file);
      return [{ ...piece, file: a.file, at: a.at }];
    });
  }

  parts(clip: string) {
    return this.asked.filter((a) => a.to === "door" && a.clip === clip && a.method === "PUT");
  }
}

const header = (headers: Record<string, string>, name: string) => Object.entries(headers).find(([k]) => k.toLowerCase() === name)?.[1];
