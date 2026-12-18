import { expect, test, type APIRequestContext, type APIResponse } from "@playwright/test";

// API checks next to the UI steps. Every call records its X-Trace-Id as an annotation on the test, so the observer
// can link a failed step to its trace in Jaeger.

export class Api {
  constructor(private readonly request: APIRequestContext) {}

  async call(method: string, path: string, body?: unknown): Promise<APIResponse> {
    const response = await this.request.fetch(path, { method, data: body, failOnStatusCode: false });
    const trace = response.headers()["x-trace-id"];
    test.info().annotations.push({ type: "api", description: `${method} ${path} -> ${response.status()}${trace ? ` trace ${trace}` : ""}` });
    return response;
  }

  async json<T = any>(method: string, path: string, body?: unknown): Promise<T> {
    const response = await this.call(method, path, body);
    expect(response.ok(), `${method} ${path} -> ${response.status()} ${await response.text()}`).toBeTruthy();
    return (await response.json()) as T;
  }

  get<T = any>(path: string) {
    return this.json<T>("GET", path);
  }

  post<T = any>(path: string, body: unknown = {}) {
    return this.json<T>("POST", path, body);
  }

  put<T = any>(path: string, body: unknown) {
    return this.json<T>("PUT", path, body);
  }
}

/** Polls until fn returns a truthy value (or the timeout), and returns it. */
export async function eventually<T>(fn: () => Promise<T | undefined | null | false>, timeoutMs: number, what: string): Promise<T> {
  const deadline = Date.now() + timeoutMs;
  let last: unknown;
  while (Date.now() < deadline) {
    try {
      const value = await fn();
      if (value) return value as T;
    } catch (e) {
      last = e;
    }
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error(`not within ${timeoutMs} ms: ${what}${last ? ` (last error: ${last})` : ""}`);
}
