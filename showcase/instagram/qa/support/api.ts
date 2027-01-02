import { setTimeout as sleep } from "node:timers/promises";
import { request, type ClientRequest } from "node:http";
import { BASE_URL, direct } from "./env.ts";

// The public API as one person (contracts/openapi/public-api.yaml). Without Playwright, so that scripts can use the same.

export interface Answer {
  status: number;
  body: any; // the JSON, or null
  trace?: string;
}
export interface Call {
  as?: string;
  method: string;
  path: string;
  body?: unknown;
  headers?: Record<string, string>;
  seconds?: number;
}

/** Hears of every call, so that a journey can write the trace ids down. */
export const heard: { by: (line: string, method: string) => void } = { by: () => {} };

function open({ as, method, path, body, headers = {}, seconds = 10 }: Call): { call: ClientRequest; text: string; answer: Promise<Answer> } {
  const text = body === undefined ? "" : JSON.stringify(body);
  const given = { ...(as ? { "X-Acting-As": as } : {}), ...(text ? { "Content-Type": "application/json", "Content-Length": String(Buffer.byteLength(text)) } : {}), ...headers };
  const { to, host } = direct(new URL(path, BASE_URL));
  const call = request(to, { method, headers: { Host: host, ...given }, signal: AbortSignal.timeout(seconds * 1000), agent: false });
  const answer = new Promise<Answer>((resolve, reject) => {
    call.on("error", (e) => reject(new Error(`${method} ${path}: no answer (${e.message})`)));
    call.on("response", (response) => {
      const parts: Buffer[] = [];
      response.on("data", (d) => parts.push(d)).on("error", reject).on("end", () => {
        const [came, trace] = [Buffer.concat(parts).toString(), response.headers["x-trace-id"] as string | undefined];
        heard.by(`${as ?? "nobody"}: ${method} ${path} -> ${response.statusCode}${trace ? ` trace ${trace}` : ""}`, method);
        try {
          resolve({ status: response.statusCode!, body: came ? JSON.parse(came) : null, trace });
        } catch {
          reject(new Error(`${method} ${path}: ${response.statusCode}, and no JSON: ${came.slice(0, 80)}`));
        }
      });
    });
  });
  answer.catch(() => {}); // whoever waits for it hears of it
  return { call, text, answer };
}

export function send(what: Call): Promise<Answer> {
  const { call, text, answer } = open(what);
  call.end(text);
  return answer;
}

/**
 * Requests at the same moment: each has a connection of its own and has sent everything but its last byte, and then all the last bytes go
 * out in one go, in the order given. Every one needs a body.
 */
export async function sameMoment(calls: Call[]): Promise<Answer[]> {
  const held = calls.map(open);
  await Promise.all(held.map(({ call, text, answer }) => {
    if (!text) throw new Error("setup: a request without a body can't be held back");
    return Promise.race([new Promise<void>((ok) => call.write(text.slice(0, -1), () => ok())), answer.then(() => { throw new Error("setup: answered before it was whole"); })]);
  }));
  await sleep(50); // sent isn't read yet: the server gets a moment to take all of them up, and waits for the last bytes
  for (const { call, text } of held) call.end(text.slice(-1));
  return Promise.all(held.map((h) => h.answer));
}

export class Person {
  readonly id: string;

  constructor(id: string) {
    this.id = id;
  }

  call = (method: string, path: string, body?: unknown, options: { headers?: Record<string, string>; seconds?: number } = {}) => send({ as: this.id, method, path, body, ...options });

  /** The answer's body; anything but a 2xx is an error. */
  async json<T = any>(method: string, path: string, body?: unknown): Promise<T> {
    const answer = await this.call(method, path, body);
    if (answer.status < 200 || answer.status > 299) throw new Error(`${this.id}: ${method} ${path} -> ${answer.status} ${answer.body?.code ?? ""}`);
    return answer.body as T;
  }
}

export const health = async () => (await send({ method: "GET", path: "/api/system/health" })).body as { status: string; services: Record<string, string> };
export const ready = async (service: string) => (await health()).services[service] === "UP";
export const everyServiceIsReady = async () => (await health()).status === "UP";
