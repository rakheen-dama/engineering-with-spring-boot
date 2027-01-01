import { createHmac, randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import { Agent } from "node:http";
import { send, type Answer, type Call } from "./api.ts";
import { deskPassKey } from "./env.ts";
import type { Loan } from "./truth.ts";

// A desk that hands in loans (contracts/openapi/handing-in.yaml, desk-pass.md), and does what ACCEPTANCE.md says: a request answered 502 or 503 is
// sent again, unchanged and with its key, until it gets its 202.

export const passOf = (desk: string, key = deskPassKey()) => `${desk}.${createHmac("sha256", key).update(`desk-pass:v1:${desk}`).digest("base64url")}`;
/** loanedAt as it goes out: a repeat has to be the same text. */
const body = (loans: Loan[]) => ({ loans: loans.map((l) => ({ titleId: l.titleId, loanedAt: new Date(l.at).toISOString() })) });

export interface Receipt {
  key: string;
  loans: Loan[];
  /** When it was first sent. */
  began: number;
  /** Every try, the last one with the 202. */
  tries: { sent: number; got: number; status: number; code?: string }[];
  /** loan-ingest's time in the 202, once there is one. */
  acceptedAt?: number;
}
export const lastAcceptedAt = (receipts: Receipt[]) => Math.max(...receipts.map((r) => r.acceptedAt ?? Infinity));
/** When the last 202 was here, by this machine's clock. */
export const last202 = (receipts: Receipt[]) => Math.max(...receipts.map((r) => (r.acceptedAt ? r.tries.at(-1)!.got : Infinity)));

export class Desk {
  readonly id: string;

  constructor(id = "qa-1") {
    this.id = id;
  }

  /** The request itself. `pass`: another one, or none (null). */
  request(loans: Loan[], key: string, { pass = passOf(this.id), agent, seconds = 10 }: { pass?: string | null; agent?: Agent; seconds?: number } = {}): Call {
    return { method: "POST", path: "/v1/loans", body: body(loans), headers: { "Idempotency-Key": key, ...(pass === null ? {} : { Authorization: `Bearer ${pass}` }) }, seconds, agent };
  }
  /** Once, whatever the answer is. */
  try = (loans: Loan[], key: string = randomUUID(), options: { pass?: string | null } = {}): Promise<Answer> => send(this.request(loans, key, options));

  /** Until it has its 202. Anything but 202, 502 and 503 ends it: nothing the journeys do should lead to that. `lenient`, for what isn't a journey: 504 and no answer at all are sent again too. */
  async handIn(loans: Loan[], { key = randomUUID() as string, agent, signal, receipt = { key, loans, began: Date.now(), tries: [] }, lenient = false }: { key?: string; agent?: Agent; signal?: AbortSignal; receipt?: Receipt; lenient?: boolean } = {}): Promise<Receipt> {
    for (;;) {
      signal?.throwIfAborted();
      const answer = await send(this.request(loans, key, { agent }));
      receipt.tries.push({ sent: answer.sent, got: answer.got, status: answer.status, code: answer.code });
      if (answer.status === 202) {
        receipt.acceptedAt = acceptedAt(answer, loans.length);
        return receipt;
      }
      if (![502, 503, ...(lenient ? [0, 504] : [])].includes(answer.status)) throw new Error(`handing in ${loans.length} loans (key ${key}): ${answer.status} ${answer.code ?? ""}, neither 202 nor 502 or 503`);
      await sleep(1000, undefined, { signal }); // every 503 says Retry-After: 1
    }
  }
}

/** What a 202 has to say. */
export function acceptedAt(answer: Answer, loans: number): number {
  const at = Date.parse(answer.body?.acceptedAt);
  if (answer.status !== 202 || answer.body.accepted !== loans || Number.isNaN(at)) throw new Error(`a 202 for ${loans} loans was expected: ${answer.status} ${JSON.stringify(answer.body).slice(0, 200)}`);
  return at;
}

/** All of them over so many connections, each of which stays open and sends one request after the other. */
export async function overConnections(desk: Desk, requests: Loan[][], connections: number, options: { signal?: AbortSignal; lenient?: boolean } = {}): Promise<Receipt[]> {
  const [receipts, waiting]: [Receipt[], Loan[][]] = [[], [...requests]];
  await Promise.all(Array.from({ length: connections }, async () => {
    const agent = new Agent({ keepAlive: true, maxSockets: 1 });
    try {
      for (let next = waiting.shift(); next; next = waiting.shift()) receipts.push(await desk.handIn(next, { agent, ...options }));
    } finally {
      agent.destroy();
    }
  }));
  return receipts;
}

/** So many loans a second for so many seconds, whatever becomes of the requests before: twenty or fewer requests a second, each due at its time. */
export class Rush {
  readonly receipts: Receipt[] = [];
  readonly began = Date.now();
  /** When the last request goes out for the first time. */
  readonly ends: number;
  private over = false;
  /** Every request has its 202. */
  readonly done: Promise<Receipt[]>;

  constructor(desk: Desk, { loansPerSecond, seconds, titles, signal, lenient }: { loansPerSecond: number; seconds: number; titles: string[]; signal?: AbortSignal; lenient?: boolean }) {
    const perRequest = Math.max(1, Math.round(loansPerSecond / 20));
    const requests = Math.round((loansPerSecond * seconds) / perRequest);
    const every = (perRequest / loansPerSecond) * 1000;
    this.ends = this.began + requests * every;
    // Every title gets enough, the first ones more: 2 parts for the last, one more for each before it.
    const parts = titles.flatMap((t, i) => Array.from({ length: titles.length - i + 1 }, () => t));
    let n = 0;
    this.done = (async () => {
      const all: Promise<Receipt>[] = [];
      for (let i = 0; i < requests && !this.over; i++) {
        const due = this.began + i * every;
        if (due > Date.now()) await sleep(due - Date.now(), undefined, { signal });
        const at = Date.now();
        const receipt: Receipt = { key: randomUUID(), loans: Array.from({ length: perRequest }, () => ({ titleId: parts[(n++ * 7919) % parts.length], at })), began: at, tries: [] };
        this.receipts.push(receipt);
        const answered = desk.handIn(receipt.loans, { key: receipt.key, receipt, signal, lenient });
        answered.catch(() => {}); // heard below
        all.push(answered);
      }
      return Promise.all(all);
    })();
    this.done.catch(() => {}); // whoever waits for it hears of it
  }
  /** No new requests; those under way go on to their 202. */
  enough(): Promise<Receipt[]> {
    this.over = true;
    return this.done;
  }
  get loans() {
    return this.receipts.flatMap((r) => r.loans);
  }
  /** Requests that went out before this moment and have no 202 yet. */
  unanswered = (before: number) => this.receipts.filter((r) => !r.acceptedAt && r.began < before);
  /** The answers that weren't a 202, as "502 upstream-unavailable: 12". */
  failures(): Record<string, number> {
    const found: Record<string, number> = {};
    for (const t of this.receipts.flatMap((r) => r.tries)) if (t.status !== 202) found[`${t.status} ${t.code ?? ""}`.trim()] = (found[`${t.status} ${t.code ?? ""}`.trim()] ?? 0) + 1;
    return found;
  }
}
