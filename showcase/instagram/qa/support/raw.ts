import { request } from "node:http";
import { direct } from "./env.ts";

// A file from the edge, or bytes to the upload door. An address of the door is a permission: no error shows one.

export interface Raw {
  status: number;
  headers: Record<string, string | string[] | undefined>;
  body: Buffer;
}

export function raw(address: string, { method = "GET", headers = {}, body, seconds = 30 }: { method?: string; headers?: Record<string, string>; body?: Buffer | string; seconds?: number } = {}): Promise<Raw> {
  const { to, host } = direct(address);
  const where = `${method} ${to.host}${to.pathname}`;
  return new Promise((resolve, reject) => {
    const bytes = body === undefined ? undefined : Buffer.from(body as Buffer);
    const call = request(to, { method, agent: false, signal: AbortSignal.timeout(seconds * 1000), headers: { Host: host, ...(bytes ? { "Content-Length": String(bytes.length) } : {}), ...headers } });
    call.on("error", (e) => reject(new Error(`${where}: no answer (${e.message})`)));
    call.on("response", (response) => {
      const parts: Buffer[] = [];
      response.on("data", (d) => parts.push(d)).on("error", reject).on("end", () => resolve({ status: response.statusCode!, headers: response.headers, body: Buffer.concat(parts) }));
    });
    call.end(bytes);
  });
}
