import { once } from "node:events";
import { request as httpRequest, type ClientRequest } from "node:http";
import { setTimeout as sleep } from "node:timers/promises";
import { test } from "@playwright/test";
import { BASE_URL } from "./env";

// Requests that really arrive at once. Each gets a connection of its own and is sent up to its last byte; when every one is
// that far, the last bytes go out together. No service can begin with one before that.

export interface Prepared {
  method: string;
  path: string;
  headers: Record<string, string>;
  body: unknown;
}

export interface Answer<T = any> {
  status: number;
  body: T;
  traceId: string | null;
  ms: number;
}

const LIMIT_MS = 30_000;

export async function atOnce(requests: Prepared[], baseUrl = BASE_URL): Promise<Answer[]> {
  const signal = AbortSignal.timeout(LIMIT_MS);
  const ready = await Promise.all(requests.map((r) => upToTheLastByte(r, baseUrl, signal)));
  await sleep(200); // sent isn't received: the server takes up every connection and waits for the rest of each
  const answers = ready.map(({ request }) => answerTo(request));
  for (const { request, last } of ready) request.end(last);
  const all = await Promise.all(answers);
  all.forEach((a, i) => test.info().annotations.push({ type: "api", description: `at once: ${requests[i].method} ${requests[i].path} -> ${a.status}${a.traceId ? ` trace ${a.traceId}` : ""}` }));
  return all;
}

async function upToTheLastByte({ method, path, headers, body }: Prepared, baseUrl: string, signal: AbortSignal) {
  const bytes = Buffer.from(JSON.stringify(body));
  const request = httpRequest(new URL(path, baseUrl), { method, agent: false, signal, headers: { ...headers, "Content-Type": "application/json", "Content-Length": bytes.length } });
  const failed = once(request, "error").then(([e]) => Promise.reject(e));
  await Promise.race([new Promise<void>((sent, no) => request.write(bytes.subarray(0, -1), (e) => (e ? no(e) : sent()))), failed]);
  failed.catch(() => {}); // from here on answerTo() hears of it
  return { request, last: bytes.subarray(-1) };
}

async function answerTo(request: ClientRequest): Promise<Answer> {
  const sent = Date.now();
  return new Promise((resolve, reject) => {
    request.once("error", reject);
    request.once("response", async (response) => {
      try {
        let text = "";
        for await (const chunk of response.setEncoding("utf8")) text += chunk;
        resolve({ status: response.statusCode!, body: text ? JSON.parse(text) : null, traceId: (response.headers["x-trace-id"] as string) ?? null, ms: Date.now() - sent });
      } catch (e) {
        reject(e);
      }
    });
  });
}
