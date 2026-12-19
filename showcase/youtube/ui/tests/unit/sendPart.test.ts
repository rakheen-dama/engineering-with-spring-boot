import assert from "node:assert/strict";
import { test } from "node:test";
import { sendPart } from "../../src/logic/sendPart.ts";

/** An XMLHttpRequest whose network is in the test's hands; it keeps its own `timeout`, as a browser's does. */
class Wire {
  static last: Wire;
  upload: { onprogress?: (e: { loaded: number }) => void } = {};
  timeout = 0;
  status = 0;
  aborted = false;
  onload?: () => void;
  onerror?: () => void;
  onabort?: () => void;
  ontimeout?: () => void;
  onloadend?: () => void;
  constructor() {
    Wire.last = this;
  }
  open() {}
  send() {
    if (this.timeout) setTimeout(() => this.aborted || this.status || (this.ontimeout?.(), this.onloadend?.()), this.timeout);
  }
  abort() {
    if (this.aborted || this.status) return;
    this.aborted = true;
    this.onabort?.();
    this.onloadend?.();
  }
  getResponseHeader() {
    return '"etag"';
  }
  answers(status: number) {
    this.status = status;
    this.onload?.();
    this.onloadend?.();
  }
}

const PART = 20_000;

function sending(t: { mock: typeof test.mock }) {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  Object.assign(globalThis, { XMLHttpRequest: Wire });
  const cut = new AbortController();
  const seen: number[] = [];
  let outcome: unknown;
  void sendPart("door", new Blob([new Uint8Array(PART)]), (b) => seen.push(b), cut.signal).then((o) => (outcome = o));
  const pass = async (ms: number) => {
    t.mock.timers.tick(ms);
    for (let i = 0; i < 5; i++) await Promise.resolve();
  };
  return { wire: Wire.last, cut, seen, pass, outcome: () => outcome };
}

test("a part may take as long as it likes, if bytes move", async (t) => {
  const { wire, seen, pass, outcome } = sending(t);
  for (let i = 1; i <= 20; i++) {
    await pass(29_000);
    wire.upload.onprogress!({ loaded: i * 1000 });
  }
  assert.equal(outcome(), undefined);
  wire.answers(200);
  await pass(0);
  assert.deepEqual(outcome(), { status: 200, etag: '"etag"' });
  assert.equal(seen.length, 20);
  await pass(60_000);
  assert.equal(wire.aborted, false);
});

test("30 s without a byte is no answer", async (t) => {
  const { wire, pass, outcome } = sending(t);
  wire.upload.onprogress!({ loaded: 1000 });
  await pass(20_000);
  wire.upload.onprogress!({ loaded: 1000 }); // says nothing new
  await pass(10_000);
  assert.deepEqual(outcome(), { status: 0, etag: null });
  assert.equal(wire.aborted, true);
});

// The browser counts what it has given to the system, and the system may hold the last of it for long on a slow line.
test("all of it handed over: the answer may take two minutes, and no longer", async (t) => {
  const { wire, pass, outcome } = sending(t);
  wire.upload.onprogress!({ loaded: PART });
  await pass(119_000);
  assert.equal(wire.aborted, false);
  await pass(1_000);
  assert.equal(wire.aborted, true);
  assert.deepEqual(outcome(), { status: 0, etag: null });
});

test("discarded: cut off at once", async (t) => {
  const { wire, cut, pass, outcome } = sending(t);
  cut.abort();
  await pass(0);
  assert.equal(wire.aborted, true);
  assert.deepEqual(outcome(), { status: 0, etag: null });
});
