import { expect, test, type APIRequestContext, type APIResponse } from "@playwright/test";

// API checks next to the UI steps. Every call records its X-Trace-Id as an annotation on the test, so the observer
// can link a failed step to its trace in Jaeger.

export class Api {
  constructor(protected readonly request: APIRequestContext) {}

  /** Who it acts as (X-Acting-As). */
  protected headers(): Record<string, string> {
    return {};
  }

  async call(method: string, path: string, body?: unknown, more: Record<string, string> = {}): Promise<APIResponse> {
    const response = await this.request.fetch(path, { method, data: body, headers: { ...this.headers(), ...more }, failOnStatusCode: false });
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

/**
 * Asks until fn answers with something truthy, and returns it. The answer must be there by the deadline (a time, as from
 * Date.now()), because "within N s" runs from a step's action, not from when this check happens to start.
 */
export async function by<T>(deadline: number, what: string, fn: () => Promise<T | undefined | null | false>, everyMs = 250): Promise<T> {
  const started = Date.now();
  let last: unknown;
  do {
    try {
      const value = await fn();
      if (value && Date.now() <= deadline) return value as T;
      last = undefined;
    } catch (e) {
      last = e;
    }
    // More often near the end, so that what came just in time isn't seen too late.
    await new Promise((r) => setTimeout(r, Math.min(everyMs, Math.max(20, (deadline - Date.now()) / 2))));
  } while (Date.now() < deadline);
  throw new Error(`not in time (asked for ${Math.round((Date.now() - started) / 1000)} s): ${what}${last ? ` (last error: ${last})` : ""}`);
}

/** What is left of a limit, for Playwright's own timeouts; never 0, which would mean "no limit". */
export const left = (deadline: number) => Math.max(1, deadline - Date.now());
