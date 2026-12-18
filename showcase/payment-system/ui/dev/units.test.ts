// npm test: the parts of the UI that are plain functions, and the signing example against the contract's vectors.
import assert from "node:assert/strict";
import { readFileSync, writeFileSync, mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
import { pathToFileURL } from "node:url";
import { bytes, money, parseAmount, plainAmount, signed } from "../src/app/format.ts";
import { signingExample } from "../src/app/signingExample.ts";

test("amounts are minor units, shown in their currency", () => {
  assert.equal(money(2499, "usd"), "$24.99");
  assert.equal(money(5, "eur"), "€0.05");
  assert.equal(money(99_999_999, "gbp"), "£999,999.99");
  assert.equal(money(500, "jpy"), "¥500"); // no minor unit
});

test("the ledger's amounts have a sign, and zero has none", () => {
  assert.deepEqual([signed(1200, "usd"), signed(-1200, "usd"), signed(0, "usd")], ["+$12.00", "−$12.00", "$0.00"]);
});

test("a typed amount becomes exactly the minor units meant, or nothing", () => {
  assert.deepEqual(["12.50", "12.5", "12", " 0.07 ", "1.15", "999999.99"].map((t) => parseAmount(t, "usd")), [1250, 1250, 1200, 7, 115, 99_999_999]);
  for (const wrong of ["", "0", "0.00", "12.505", "-1", "1e3", "1,000", "abc", "1000000", "1."]) assert.equal(parseAmount(wrong, "usd"), null, wrong);
  assert.equal(parseAmount(plainAmount(1250, "usd"), "usd"), 1250);
});

test("bytes as the backend's facts write them", () => {
  assert.deepEqual([bytes(0), bytes(1_258_291), bytes(999_999_999)], ["0 bytes", "1.3 MB", "1000.0 MB"]);
});

test("the signing example on Developers gives the contract's signatures", async () => {
  const vector = JSON.parse(readFileSync(path.resolve(import.meta.dirname, "../../contracts/vectors/request-signature.json"), "utf8"));
  const file = path.join(mkdtempSync(path.join(tmpdir(), "copperbell-example-")), "example.mjs");
  writeFileSync(file, signingExample(vector.publishableKey, "http://localhost:31100"));
  process.env.COPPERBELL_SECRET_KEY = vector.secretKey;
  const { sign } = await import(pathToFileURL(file).href);
  for (const r of vector.requests) {
    const headers = sign(r.method, r.target, r.body, r.idempotencyKey ?? "", r.timestamp, r.nonce);
    assert.equal(headers["X-Signature"], r.signature, r.name);
    assert.equal(headers["Idempotency-Key"], r.idempotencyKey ?? undefined);
  }
});
