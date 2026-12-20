import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

// The vectors are the contract with the Java services and companions: test the recorder, the uploader and the playback with them.
test("the contracts' vectors can be read from here", () => {
  const vectors = JSON.parse(readFileSync(new URL("../../../contracts/vectors/figures.json", import.meta.url), "utf8"));
  assert.ok(vectors.cases.length > 0);
});
