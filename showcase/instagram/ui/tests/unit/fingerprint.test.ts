import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { fingerprint } from "../../src/logic/fingerprint.ts";

const { cases } = JSON.parse(readFileSync(new URL("../../../contracts/vectors/fingerprint.json", import.meta.url), "utf8"));
assert.ok(cases.length >= 6);
for (const { sizeBytes, fingerprint: expected } of cases)
  test(`fingerprint: ${sizeBytes} bytes`, async () => {
    const bytes = new Uint8Array(sizeBytes);
    for (let i = 0; i < sizeBytes; i++) bytes[i] = (i * 31 + Math.floor(i / 65536)) % 251;
    assert.equal(await fingerprint(new Blob([bytes])), expected);
  });
