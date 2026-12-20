import { readFileSync } from "node:fs";
import { Gone, type Journal } from "../../src/recorder/journal.ts";
import type { Answer, Send } from "../../src/recorder/send.ts";
import type { Entry, Refusal, Stored } from "../../src/recorder/types.ts";

export const contract = (file: string) => JSON.parse(readFileSync(new URL(`../../../contracts/${file}`, import.meta.url), "utf8"));

/** Lets every promise that can settle do so; node's mocked timers leave setImmediate alone. */
export const settle = async () => {
  for (let i = 0; i < 20; i++) await new Promise((r) => setImmediate(r));
};

/** The journal, in memory: what is in it survives the page. `broken`: every write fails. `unreadable`: so many reads do. */
export class MemoryJournal implements Journal {
  rows = new Map<string, Stored>();
  log: Entry[] = [];
  broken = false;
  unreadable = 0;
  writes = 0;
  attempts = 0;

  /** The site's data is cleared. */
  clear() {
    this.rows.clear();
    this.log = [];
  }
  private async read<T>(what: () => T): Promise<T> {
    await null;
    if (this.unreadable > 0 && this.unreadable--) throw new DOMException("Internal error.", "UnknownError");
    return structuredClone(what());
  }
  private row(id: string): Stored {
    const row = this.rows.get(id);
    if (!row) throw new Gone();
    return row;
  }
  private async write(change: () => void) {
    await null;
    this.attempts++;
    if (this.broken) throw new Error("full");
    this.writes++;
    change();
  }
  recordings = () => this.read(() => [...this.rows.values()]);
  entries = (id: string) => this.read(() => this.log.filter((e) => e.activityId === id));
  start = (recording: Stored, entry: Entry) => this.write(() => {
    this.rows.set(recording.activityId, structuredClone(recording));
    this.log.push(structuredClone(entry));
  });
  append = (entry: Entry) => this.write(() => {
    this.row(entry.activityId);
    this.log.push(structuredClone(entry));
  });
  finish = (entry: Entry) => this.write(() => {
    this.row(entry.activityId).status = "finished";
    this.log.push(structuredClone(entry));
  });
  refuse = (id: string, refusal: Refusal) => this.write(() => void Object.assign(this.row(id), { status: "refused", refusal }));
  forget = (id: string) => this.write(() => {
    this.rows.delete(id);
    this.log = this.log.filter((e) => e.activityId !== id);
  });
  points = (id: string) => this.log.filter((e) => e.activityId === id).flatMap((e) => e.points.at);
}

export interface Asked { method: string; path: string; as: string; body: any }

/**
 * A server that keeps points by position and completes as vectors/saving.json says. `instead` answers for it; "lost": it has
 * done what was asked, and the answer never comes.
 */
export class Server {
  asked: Asked[] = [];
  chunks = new Map<string, Map<number, number>>();
  complete = new Map<string, any>();
  instead: ((asked: Asked, n: number) => Answer | "lost" | undefined) | null = null;

  send: Send = async ({ method, path, as, body }) => {
    const asked = { method, path, as, body: structuredClone(body) };
    this.asked.push(asked);
    const instead = this.instead?.(asked, this.asked.length);
    if (instead && instead !== "lost") return instead;
    const answer = this.answer(asked);
    return instead === "lost" ? { status: 0, json: null } : answer;
  };

  private answer({ path, body }: Asked): Answer {
    if (path.endsWith("/live")) return { status: 204, json: null };
    const [, , , athlete, , id, , first] = path.split("/");
    const key = `${athlete}/${id}`;
    const chunks = this.chunks.get(key) ?? new Map<number, number>();
    this.chunks.set(key, chunks);
    if (first !== undefined) {
      if (!chunks.has(Number(first))) chunks.set(Number(first), body.at.length);
      return { status: 204, json: null };
    }
    let known = 0;
    for (const [from, n] of [...chunks].sort(([a], [b]) => a - b)) if (from <= known) known = Math.max(known, from + n);
    if (!this.complete.has(key) && known < body.points) return { status: 409, json: { code: "points-missing", missingFrom: known } };
    if (!this.complete.has(key)) this.complete.set(key, { activityId: id, type: body.type, state: "COMPLETE", distanceMeters: 1, facts: [] });
    return { status: 200, json: this.complete.get(key) };
  }
}
