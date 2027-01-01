import { setTimeout as sleep } from "node:timers/promises";
import { Agent, request, type ClientRequest } from "node:http";
import { BASE_URL } from "./env.ts";
import type { Kind, State, Window } from "./times.ts";

// The public API (contracts/openapi). Without Playwright, so that the scripts in load/ and exploratory/ use the same.

export interface Answer {
  /** 0: there was none. */
  status: number;
  body: any; // the JSON, or null
  code?: string;
  trace?: string;
  headers: Record<string, string | string[] | undefined>;
  /** When it was asked for, and when the answer was whole, by this machine's clock. */
  sent: number;
  got: number;
}
export interface Call {
  method?: string;
  path: string;
  body?: unknown;
  headers?: Record<string, string>;
  seconds?: number;
  agent?: Agent;
}

/** Hears of every call, so that a journey can write the trace ids down. */
export const heard: { by: (method: string, path: string, status: number, trace?: string) => void } = { by: () => {} };

function open({ method = "GET", path, body, headers = {}, seconds = 10, agent }: Call): { call: ClientRequest; text: string; answer: Promise<Answer> } {
  const text = body === undefined ? "" : JSON.stringify(body);
  const sent = Date.now();
  const call = request(new URL(path, BASE_URL), {
    method, agent: agent ?? false, signal: AbortSignal.timeout(seconds * 1000),
    headers: { ...(text ? { "Content-Type": "application/json", "Content-Length": String(Buffer.byteLength(text)) } : {}), ...headers },
  });
  const answer = new Promise<Answer>((resolve) => {
    const none = (e: Error) => resolve({ status: 0, body: null, code: `no answer (${e.message})`, headers: {}, sent, got: Date.now() });
    call.on("error", none);
    call.on("response", (response) => {
      const parts: Buffer[] = [];
      response.on("data", (d) => parts.push(d)).on("error", none).on("end", () => {
        const [status, came, trace] = [response.statusCode!, Buffer.concat(parts).toString(), response.headers["x-trace-id"] as string | undefined];
        heard.by(method, path, status, trace);
        let json: any = null;
        try {
          json = came ? JSON.parse(came) : null;
        } catch {
          json = { notJson: came.slice(0, 200) };
        }
        resolve({ status, body: json, code: json?.code, trace, headers: response.headers, sent, got: Date.now() });
      });
    });
  });
  return { call, text, answer };
}

/** Never fails: no answer is status 0. */
export function send(what: Call): Promise<Answer> {
  const { call, text, answer } = open(what);
  call.end(text);
  return answer;
}

/** Requests at the same moment: each has a connection of its own and has sent everything but its last byte; then all the last bytes go out in one go. */
export async function sameMoment(calls: Call[]): Promise<Answer[]> {
  const held = calls.map(open);
  await Promise.all(held.map(({ call, text, answer }) =>
    Promise.race([new Promise<void>((ok) => call.write(text.slice(0, -1), () => ok())), answer.then(() => { throw new Error("setup: answered before it was whole"); })])));
  await sleep(50); // sent isn't read yet: the server gets a moment to take all of them up
  for (const { call, text } of held) call.end(text.slice(-1));
  return Promise.all(held.map((h) => h.answer));
}

/** The answer's body; anything but a 2xx is an error. */
export async function json<T = any>(path: string, method = "GET", body?: unknown): Promise<T> {
  const answer = await send({ method, path, body });
  if (answer.status < 200 || answer.status > 299) throw new Error(`${method} ${path} -> ${answer.status} ${answer.code ?? ""}`);
  return answer.body as T;
}

export interface Row {
  rank: number;
  titleId: string;
  title: string | null;
  author: string | null;
  loans: number;
}
interface Fresh {
  zone: string;
  computedAt: string;
  countedUpTo: string;
  serverTime: string;
  state: State;
}
export interface BoardAnswer extends Fresh {
  window: Window;
  start: string | null;
  end: string | null;
  revision: number;
  loans: number;
  incomplete: boolean;
  waiting: number;
  titles: Row[];
  facts: { key: string; text: string }[];
}
export interface SheetHead {
  kind: Kind;
  id: string;
  start: string;
  end: string;
  openUntil: string;
  openUntilDay: string;
  status: "open" | "final" | "incomplete";
  loans: number;
  cameInLater: number;
  revision: number;
}
export interface SheetsAnswer extends Fresh {
  revision: number;
  sheets: SheetHead[];
}
export type SheetAnswer = Fresh & SheetHead & { titles: Row[] };
export interface TitleAnswer extends Omit<Fresh, "computedAt"> {
  titleId: string;
  windows: { window: Window; rank: number | null; loans: number | null }[];
  days: { id: string; status: string; rank: number | null; loans: number | null }[];
}
export interface CountingAnswer extends Fresh {
  revision: number;
  partitions: { partition: number; waiting: number; countedUpTo: string; held: boolean }[];
  repeats: { requests: number; lastMinute: number };
  setAside: { count: number };
  gaps: { count: number };
}
export interface Compared {
  window: "ever" | "today" | "this-month";
  titlesCompared: number;
  titlesNotListed: number;
  handedIn: number;
  counted: number;
  differ: number;
  differing: unknown[];
}
export interface DesksAnswer {
  ready: boolean;
  lending: { loansPerSecond: number };
  loans: { lent: number; handedIn: number; toHandIn: number };
  requests: { waiting: number; repeated: number };
  van: { outOfReach: boolean };
  line: { cut: boolean };
  answersToLose: number;
  comparison: { id: number; status: "running" | "done" | "failed"; reason: string | null; windows: Compared[] } | null;
}

export const askBoard = (window: Window, limit = 1000, seconds = 5) => send({ path: `/v1/board/${window}?limit=${limit}`, seconds });
export const board = (window: Window, limit = 1000) => json<BoardAnswer>(`/v1/board/${window}?limit=${limit}`);
export const sheets = () => json<SheetsAnswer>("/v1/sheets");
export const sheet = (kind: Kind, id: string) => json<SheetAnswer>(`/v1/sheets/${kind}/${id}?limit=1000`);
export const title = (id: string) => json<TitleAnswer>(`/v1/titles/${id}`);
export const counting = () => json<CountingAnswer>("/api/counting");
export const health = () => json<{ status: string; services: Record<string, string> }>("/api/system/health");
export const isReady = async (service: string) => (await health()).services[service] === "UP";
export const everyServiceIsReady = async () => (await health()).status === "UP";

export const desks = {
  now: () => json<DesksAnswer>("/api/demo/desks"),
  lend: (loansPerSecond: number) => json<DesksAnswer>("/api/demo/lending", "PUT", { loansPerSecond }),
  van: (outOfReach: boolean) => json<DesksAnswer>("/api/demo/van", "PUT", { outOfReach }),
  line: (cut: boolean) => json<DesksAnswer>("/api/demo/line", "PUT", { cut }),
};
/** The desks lend nothing, everything is handed in, and nobody is cut off. */
export async function desksRest(): Promise<boolean> {
  const now = await desks.now();
  if (now.lending.loansPerSecond) await desks.lend(0);
  if (now.van.outOfReach) await desks.van(false);
  if (now.line.cut) await desks.line(false);
  return now.ready && !now.lending.loansPerSecond && !now.van.outOfReach && !now.line.cut && !now.requests.waiting && !now.loans.toHandIn && now.comparison?.status !== "running";
}
