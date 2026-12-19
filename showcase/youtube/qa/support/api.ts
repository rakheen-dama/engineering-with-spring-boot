import { open } from "node:fs/promises";
import { expect, test, type APIRequestContext, type APIResponse } from "@playwright/test";
import { PART, partsOf, type TestFile } from "./files";
import { by } from "./wait";

// The public API as one of the four people. Every call writes its X-Trace-Id on the test, so the observer can link a
// failed step to its trace in Jaeger.

export type Name = "Mara" | "Tomas" | "Ines" | "Wil";
export type Status = "unfinished" | "finishing" | "uploaded" | "processing" | "ready" | "refused";

export interface Processing {
  workflowId: string;
  state: "running" | "finished";
  steps: { step: string; state: string; startedAt: string | null; endedAt: string | null }[];
  pieces: { total: number; done: number; tries: number } | null;
  qualities: { name: string; pieces: { state: string; tries: number }[] }[];
  trouble?: { what: string } | null;
  facts?: Fact[];
}
export interface Fact {
  key: string;
  text: string;
}
export interface ClipView {
  id: string;
  title: string;
  status: Status;
  version: number;
  lengthSeconds: number | null;
  refusal: { reason: string; text: string } | null;
  processing: Processing | null;
}
export interface Watch {
  playlistUrl: string;
  lengthSeconds: number;
  sound: boolean;
  qualities: { name: string; width: number; height: number; bitsPerSecond: number }[];
}

export class Person {
  constructor(private readonly request: APIRequestContext, readonly name: Name) {}

  async call(method: string, path: string, body?: unknown): Promise<APIResponse> {
    const response = await this.request.fetch(path, { method, data: body, headers: { "X-Acting-As": this.name.toLowerCase() }, failOnStatusCode: false, timeout: 15_000 });
    const trace = response.headers()["x-trace-id"];
    const notes = test.info().annotations;
    // Polling would bury the rest: of calls that only ask, one of a kind is enough.
    const description = `${this.name}: ${method} ${path} -> ${response.status()}`;
    if (method !== "GET" || !notes.some((n) => n.description?.startsWith(description))) notes.push({ type: "api", description: `${description}${trace ? ` trace ${trace}` : ""}` });
    return response;
  }

  async get<T = any>(path: string): Promise<T> {
    return this.json("GET", path);
  }

  async json<T = any>(method: string, path: string, body?: unknown): Promise<T> {
    const response = await this.call(method, path, body);
    if (!response.ok()) throw new Error(`${this.name}: ${method} ${path} -> ${response.status()} ${(await response.json().catch(() => ({}))).code ?? ""}`);
    return (await response.json()) as T;
  }

  /** A refusal: the status and the ProblemDetail's code. */
  async refused(method: string, path: string, status: number, code: string, body?: unknown) {
    const response = await this.call(method, path, body);
    const problem = await response.json().catch(() => ({}));
    expect({ status: response.status(), code: problem.code }, `${this.name}: ${method} ${path}`).toEqual({ status, code });
    return problem;
  }

  clip = (id: string) => this.get<ClipView>(`/api/clips/${id}`);
  watch = (id: string) => this.get<Watch>(`/api/clips/${id}/watch`);
  ownClips = async () => (await this.get<{ items: ClipView[] }>("/api/bench/clips?limit=50")).items;
  steps = (id: string) => this.get<Processing>(`/api/clips/${id}/steps`);

  /** The steps if processing answers at all; null while there is no run, or nobody to ask. */
  async stepsNow(id: string): Promise<Processing | null> {
    const response = await this.call("GET", `/api/clips/${id}/steps`);
    return response.ok() ? response.json() : null;
  }

  async onShelf(id: string): Promise<boolean> {
    const { benches } = await this.get("/api/shelf");
    return benches.some((b: any) => b.clips.some((c: any) => c.id === id));
  }

  /** Where this clip would be picked up, as the shelf says it. */
  async leftOff(id: string): Promise<{ position: number | null; facts: Fact[] }> {
    const { items, facts } = await this.get<{ items: { clip: { id: string }; position: number }[]; facts: Fact[] }>("/api/positions");
    return { position: items.find((i) => i.clip.id === id)?.position ?? null, facts };
  }

  /** Until the clip has this status. Gives up at once when it can't get there any more. */
  async becomes(id: string, wanted: "ready" | "refused", deadline: number): Promise<ClipView> {
    const ended = await by(deadline, `the clip is ${wanted}`, async () => {
      const clip = await this.clip(id);
      return (clip.status === "ready" || clip.status === "refused") && clip;
    });
    expect(ended.status, ended.refusal ? `refused: ${ended.refusal.reason}` : undefined).toBe(wanted);
    return ended;
  }

  /** The page's way of uploading, without the page: for clip A, which no journey is about. */
  async upload(file: TestFile, title: string): Promise<string> {
    const { clipId, parts } = await this.json("POST", "/api/uploads", { title, summary: "", sizeBytes: file.bytes, fingerprint: file.fingerprint });
    const numbers = Array.from({ length: partsOf(file.bytes) }, (_, i) => i + 1);
    expect(parts).toBe(numbers.length);
    const source = await open(file.path);
    try {
      for (let i = 0; i < numbers.length; i += 3) {
        const some = numbers.slice(i, i + 3);
        const { items } = await this.json("POST", `/api/uploads/${clipId}/addresses`, { fingerprint: file.fingerprint, parts: some });
        await Promise.all(items.map(async ({ part, url }: { part: number; url: string }) => {
          const bytes = Buffer.alloc(Math.min(PART, file.bytes - (part - 1) * PART));
          await source.read(bytes, 0, bytes.length, (part - 1) * PART);
          const sent = await fetch(url, { method: "PUT", body: bytes, signal: AbortSignal.timeout(60_000) });
          if (sent.status !== 200) throw new Error(`part ${part} -> ${sent.status}`);
          await this.json("PUT", `/api/uploads/${clipId}/parts/${part}`, { etag: sent.headers.get("etag") });
        }));
      }
    } finally {
      await source.close();
    }
    const finished = await this.call("POST", `/api/uploads/${clipId}/finish`);
    expect(finished.status(), "finish").toBe(202);
    return clipId;
  }
}

export const health = async (request: APIRequestContext): Promise<{ status: string; services: Record<string, string> }> =>
  (await request.get("/api/system/health", { timeout: 15_000 })).json();

/** The number in "announced again 2 times: …"; 0 while there is no such fact. */
export function announcedAgain(facts: Fact[] = []): number {
  const text = facts.find((f) => f.key === "announced-again")?.text;
  if (!text) return 0;
  const found = /(\d+) times?/.exec(text)?.[1] ?? (/once/.test(text) ? 1 : /twice/.test(text) ? 2 : NaN);
  if (!Number.isFinite(Number(found))) throw new Error(`no number in "${text}"`);
  return Number(found);
}
