import { randomUUID } from "node:crypto";
import { counting, sameMoment } from "../support/api";
import { acceptedAt, Desk, passOf, type Receipt } from "../support/desk";
import { expect, test } from "../support/fixtures";
import { titlesOf } from "../support/loans";
import type { Loan } from "../support/truth";
import { within } from "../support/wait";

// ACCEPTANCE.md J3. The same request, again and again.

test("J3 the same request, again and again", async ({ journey }) => {
  const titles = titlesOf("j3", 8);
  const now = Date.now();
  const hundred = (at: number): Loan[] => Array.from({ length: 100 }, (_, i) => ({ titleId: titles[i % 8], at: at + i }));
  const [loans, key] = [hundred(now - 60_000), randomUUID() as string];
  const room = await journey.open("/counting");
  /** The operator's figures of this publication, or a later one. */
  const repeats = (revision: number) => within(5, "the counting room's figures", async () => {
    const now = await counting();
    return now.revision >= revision && now.repeats;
  }).then((r) => r.requests);
  /** The very same request, that must have its 202 at once: nothing is down. */
  const again = async (): Promise<Receipt> => {
    const answer = await journey.desk.try(loans, key);
    expect(answer.status, `202 for the same request (${answer.code ?? ""})`).toBe(202);
    return { key, loans, began: answer.sent, tries: [answer], acceptedAt: acceptedAt(answer, 100) };
  };

  await test.step("1. 100 loans of 8 titles, once more, and ten times at the same moment", async () => {
    const first = await journey.handIn(loans, { key });
    const hundredCounted = await journey.counted([first], 30);
    journey.exact(hundredCounted, "100");
    const [before, shown] = [await repeats(hundredCounted[0].revision), await room.number("repeats", "data-count")];

    const second = await again();
    const ten = await sameMoment(Array.from({ length: 10 }, () => journey.desk.request(loans, key)));
    expect(ten.map((a) => a.status), "202 each time").toEqual(Array(10).fill(202));
    const receipts = [second, ...ten.map((a) => ({ key, loans, began: a.sent, tries: [a], acceptedAt: acceptedAt(a, 100) }))];
    const boards = await journey.counted(receipts, 30);
    journey.exact(boards, "still 100");
    await room.becomes("repeats", "data-count", (n) => n > shown, Date.now() + 15_000, "the counting room shows more repeats");
    // Every copy after the first is one repeat (contracts/events.md, "The operator's figures"): not one per shard, and none forgotten.
    expect((await repeats(Math.max(...boards.map((b) => b.revision)))) - before, "eleven more, one for each time it was sent again").toBe(11);
  });

  await test.step("2. twice more while loan-counter is down", async () => {
    await journey.stop("loan-counter");
    const receipts = [await again(), await again()];
    const at = await journey.start("loan-counter");
    journey.exact(await journey.counted(receipts, 60, at), "still 100");
  });

  await test.step("3. the same loans under a new key, and other loans under the old key", async () => {
    const same = await journey.handIn(loans, { key: randomUUID() });
    const other = await journey.handIn(hundred(now - 30_000), { key });
    journey.exact(await journey.counted([same, other], 30), "both count, as new requests");
  });

  await test.step("4. another desk with the same key; no pass; a changed pass", async () => {
    const other = await journey.handIn(loans, { key, desk: new Desk("qa-2") });
    const pass = passOf("qa-1");
    const changed = (at: number) => pass.slice(0, at) + (pass[at] === "A" ? "B" : "A") + pass.slice(at + 1);
    // The last letter too: it has two bits that decoding drops (contracts/desk-pass.md).
    const last = pass.slice(0, -1) + String.fromCharCode(pass.charCodeAt(pass.length - 1) + 1);
    for (const [what, wrong] of [["without a pass", null], ["the first letter after the dot changed", changed(5)], ["one in the middle changed", changed(25)], ["the last one changed", last], ["the desk's name changed", passOf("qa-1").replace("qa-1", "qa-3")]] as const) {
      const answer = await journey.desk.try(loans, randomUUID(), { pass: wrong });
      expect([answer.status, answer.code], `401 ${what}`).toEqual([401, "pass-invalid"]);
    }
    // Beyond ACCEPTANCE.md: a request that nobody has seen before, ten times at the same moment. After the refused ones, so that those would be seen.
    const [fresh, newKey] = [hundred(now - 10_000), randomUUID()];
    const ten = await sameMoment(Array.from({ length: 10 }, () => journey.desk.request(fresh, newKey)));
    expect(ten.map((a) => a.status), "202 for a new request that comes ten times at once").toEqual(Array(10).fill(202));
    journey.truth.add(fresh);
    const receipts = [other, ...ten.map((a) => ({ key: newKey, loans: fresh, began: a.sent, tries: [a], acceptedAt: acceptedAt(a, 100) }))];
    journey.exact(await journey.counted(receipts, 30), "the other desk's request counts as its own, nothing without a right pass does, and a new one that came ten times counts once");
  });
});
