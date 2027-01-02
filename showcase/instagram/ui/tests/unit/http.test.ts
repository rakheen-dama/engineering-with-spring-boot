import assert from "node:assert/strict";
import { test } from "node:test";
import { ask, type Call } from "../../src/logic/http.ts";

test("http: nothing waits for ever, and half an answer is none", async (t) => {
  const calls: Omit<Call, "background">[] = [];
  const deadline = new AbortController();
  const asked: number[] = [];
  t.mock.method(AbortSignal, "timeout", (ms: number) => (asked.push(ms), deadline.signal));
  const open = new AbortController();
  const get = () => ask({ method: "GET", path: "/api/feed", as: "ana", signal: open.signal }, (c) => calls.push(c));
  let answer: (init: RequestInit) => Promise<Response> = async () => new Response('{"half":', { headers: { "X-Trace-Id": "t1" } });
  let sent: RequestInit = {};
  t.mock.method(globalThis, "fetch", (_: string, init: RequestInit) => answer((sent = init)));
  assert.deepEqual(await get(), { status: 0, json: null });
  assert.deepEqual([calls[0].status, calls[0].traceId], [null, "t1"]);
  assert.deepEqual(Object.keys(sent.headers as object), ["Accept", "X-Acting-As"]);

  answer = async () => new Response("<html>", { status: 502 });
  assert.equal((await get()).status, 502);

  answer = (init) => new Promise((_, reject) => init.signal!.addEventListener("abort", () => reject(init.signal!.reason)));
  const waiting = get();
  deadline.abort();
  assert.deepEqual(await waiting, { status: 0, json: null });
  assert.deepEqual(new Set(asked), new Set([14_000]));
  assert.equal(calls.length, 3);
});

test("http: what was asked for somebody else is dropped, and not written down", async (t) => {
  const open = new AbortController();
  let calls = 0;
  t.mock.method(globalThis, "fetch", (_: string, init: RequestInit) => new Promise((_, reject) => init.signal!.addEventListener("abort", () => reject(init.signal!.reason))));
  const waiting = ask({ method: "GET", path: "/api/feed", as: "ana", signal: open.signal }, () => calls++);
  open.abort();
  assert.equal((await waiting).status, 0);
  assert.equal(calls, 0);
});
