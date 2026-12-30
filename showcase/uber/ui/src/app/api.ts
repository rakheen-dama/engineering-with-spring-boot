import { ApiError } from "../logic/apiError";
import { ask, DEADLINE_MS, persist, type Answer, type Call } from "../logic/http";
import type { Problem } from "./types";

// The one place the page talks to the gateway. Every call, the driver's phone's too, is written down for "Behind the scenes".

export interface LoggedCall extends Call { id: number }

let calls: readonly LoggedCall[] = [];
const listeners = new Set<() => void>();
let nextId = 1;
export const recentCalls = () => calls;
export function onCalls(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}
export function log(call: Call) {
  calls = [{ ...call, id: nextId++ }, ...calls].slice(0, 200); // the panel shows 20; what the page repeats mustn't push a person's own calls out
  listeners.forEach((l) => l());
}

const pause = (ms: number) => new Promise<void>((then) => setTimeout(then, ms));

/** The gateway as one person (or nobody yet). Closed when somebody else takes over: no answer to one reaches the next. */
export class Client {
  readonly person: string | null;
  private readonly open = new AbortController();

  constructor(person: string | null) {
    this.person = person;
    calls = [];
  }

  close() {
    this.open.abort();
  }

  private send = (method: string, path: string, body: unknown, background: boolean) =>
    ask({ method, path, as: this.person, body, deadlineMs: DEADLINE_MS, signal: this.open.signal }, (call) => log({ ...call, background }));

  private read<T>({ status, json }: Answer): T {
    if (this.open.signal.aborted) throw new ApiError(0, { code: "dropped" });
    if (status === 0 || status >= 400) throw new ApiError(status, json !== null && typeof json === "object" ? (json as Problem) : {});
    return json as T;
  }

  /** Once: a look, or something the person can press again. */
  async call<T>(method: string, path: string, body?: unknown, background = false): Promise<T> {
    return this.read<T>(await this.send(method, path, body, background));
  }

  get = <T,>(path: string, background = false) => this.call<T>("GET", path, undefined, background);

  /** Until it is answered (contracts/phone.md, "Asking again"): the same body, so whatever was done is done once. */
  async insist<T>(method: string, path: string, body?: unknown, worthIt = () => true): Promise<T> {
    return this.read<T>(await persist(() => this.send(method, path, body, false), pause, () => !this.open.signal.aborted && worthIt()));
  }
}
