import type { Fact } from "../app/types.ts";
import { bytes, several } from "./format.ts";

/** As the browser's resource timing has it; the edge lets the page read it (contracts/media.md, "The edge"). */
export interface Entry { name: string; transferSize: number; encodedBodySize: number; serverTiming: readonly { name: string; description: string }[] }

const PUBLISHED = /\/media\/([0-9a-f-]{36})\/(?:(\d+\.(?:webp|jpg))|(\d+p)\/\d+\.m4s)$/;
const MOST = 4;

/** What the browser fetched from the edge, as facts: which size it chose, its bytes, and whether the edge had it. */
export class Fetched {
  private readonly of = new Map<string, { quality?: string; pieces: number; bytes: number; kept: number; fromStorage: number; text: string }>();
  private told: Fact[] = [];
  private readonly listeners = new Set<() => void>();

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  facts = (): Fact[] => this.told;

  add({ name, transferSize, encodedBodySize, serverTiming }: Entry) {
    const [, media, picture, quality] = PUBLISHED.exec(name) ?? [];
    if (!media) return;
    const edge = serverTiming.find((t) => t.name === "edge")?.description;
    const key = `${media} ${picture ? "picture" : "video"}`;
    const before = this.of.get(key) ?? { pieces: 0, bytes: 0, kept: 0, fromStorage: 0, text: "" };
    this.of.delete(key); // to the end: the last one fetched is told first
    if (picture) {
      this.of.set(key, { ...before, text: `The browser chose ${picture}: ${bytes(encodedBodySize)}, ${transferSize === 0 ? "from its own cache" : `from the edge${edge ? ` (${edge})` : ""}`}` });
    } else {
      const now = before.quality === quality ? { ...before } : { ...before, quality, pieces: 0, bytes: 0, kept: 0, fromStorage: 0 };
      now.pieces++;
      now.bytes += encodedBodySize;
      if (edge === "MISS") now.fromStorage++;
      else if (edge) now.kept++;
      now.text = `Video in ${quality}: ${several(now.pieces, "piece")}, ${bytes(now.bytes)}, ${now.kept} from the edge's cache, ${now.fromStorage} from storage`;
      this.of.set(key, now);
    }
    if (this.of.size > 50) this.of.delete(this.of.keys().next().value!);
    this.told = [...this.of.entries()].reverse().slice(0, MOST).map(([, { text }], i) => ({ key: `fetched-${i}`, text }));
    this.listeners.forEach((l) => l());
  }
}
