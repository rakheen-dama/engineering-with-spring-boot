import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { decide } from "../../src/logic/newest.ts";

// contracts/feeds.md, "Finding out that there is something new": the contracts' own cases.
const { cases } = JSON.parse(readFileSync(new URL("../../../contracts/vectors/newest.json", import.meta.url), "utf8"));
assert.ok(cases.length >= 12);
for (const { name, page, newest, then } of cases)
  test(`newest: ${name}`, () => {
    const items = newest.items.map(([postId, authorId]: string[]) => ({ postId, authorId }));
    assert.deepEqual(decide({ ...page, hides: (author: string) => page.hidden.includes(author) }, { items, revision: newest.revision, partial: false }), then);
  });
