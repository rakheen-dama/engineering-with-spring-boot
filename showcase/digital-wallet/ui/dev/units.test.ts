// npm test: the parts of the UI that are plain functions.
import assert from "node:assert/strict";
import { test } from "node:test";
import { money, MOST, parseAmount, plainAmount, signed, typedHandle } from "../src/app/format.ts";
import { explain, isOpen, learned, nextQuestion, said, stepWord, strip } from "../src/app/story.ts";
import type { CashOut, CashOutStatus, TopUp, TopUpStatus } from "../src/app/types.ts";

test("amounts are whole cents, shown with two digits", () => {
  assert.deepEqual([0, 5, 1250, 123_450, 1_000_000, -3000].map(money), ["0.00", "0.05", "12.50", "1,234.50", "10,000.00", "−30.00"]);
  assert.deepEqual([3000, -3000, 0].map(signed), ["+30.00", "−30.00", "0.00"]);
});

test("a typed amount becomes exactly the cents meant", () => {
  const typed: [string, number][] = [["12.50", 1250], ["12.5", 1250], ["12", 1200], [" 0.07 ", 7], ["1.15", 115], ["70.01", 7001], [".5", 50], ["007", 700], ["10000", MOST], ["10000.00", MOST], ["8.29", 829], ["1.00", 100]];
  for (const [text, cents] of typed) assert.deepEqual(parseAmount(text), { cents, problem: null }, text);
  for (let cents = 1; cents <= MOST; cents += 37) assert.equal(parseAmount(plainAmount(cents)).cents, cents);
});

test("anything else is refused with the reason, and never rounded", () => {
  const wrong: [string, RegExp][] = [
    ["", /Type an amount/], ["  ", /Type an amount/], ["12.505", /two digits/], ["0.001", /two digits/], ["0.999", /two digits/], ["12,50", /without a comma/], ["1,000", /without a comma/],
    ["-5", /above zero/], ["−5", /above zero/], ["0", /At least 0\.01/], ["0.00", /At least 0\.01/], ["10000.01", /At most 10,000\.00/], ["99999999999999999999", /At most/],
    ["1e3", /digits and one point/], ["abc", /digits and one point/], ["1.", /digits and one point/], [".", /digits and one point/], ["1.2.3", /digits and one point/], ["0x10", /digits and one point/], ["5 0", /digits and one point/], ["٥", /digits and one point/],
  ];
  for (const [text, reason] of wrong) {
    const { cents, problem } = parseAmount(text);
    assert.equal(cents, null, text);
    assert.match(problem!, reason, text);
  }
  assert.match(parseAmount("0.99", 100).problem!, /At least 1\.00/);
  assert.equal(parseAmount("1", 100).cents, 100);
});

test("a handle is found however it is written", () => {
  assert.deepEqual([" @Ben-7 ", "ada", "ADA"].map(typedHandle), ["ben-7", "ada", "ada"]);
});

const at = "2026-12-18T14:03:22.480Z";
const common = { amount: 2000, learnedBy: null, nextCheckAt: at, createdAt: at, facts: [], paymentMethod: { id: "pm_1", kind: "bank" as const, brand: "Test Bank", last4: "6789", createdAt: at } };
const cashOut = (status: CashOutStatus, steps: string[] = []): CashOut => ({ ...common, id: "co_1", status, failureCode: "account_closed", steps: steps.map((step) => ({ step, at, movementId: null })) });
const topUp = (status: TopUpStatus, steps: string[] = []): TopUp => ({ ...common, id: "tu_1", status, declineCode: "card_declined", steps: steps.map((step) => ({ step, at, movementId: null })) });

test("every state has a word, and says what it means for the money", () => {
  assert.match(explain(cashOut("unconfirmed")), /^20\.00 is on hold, we're asking the bank/);
  assert.match(explain(topUp("needs_person")), /^We're looking into it/);
  assert.match(explain(cashOut("given_back")), /\(account closed\)\. 20\.00 is back/);
  for (const status of ["requested", "on_hold", "sent", "unconfirmed", "paid", "given_back", "returned", "refused", "needs_person"] as const) assert.ok(explain(cashOut(status)) && said(cashOut(status)).word, status);
  assert.equal(said(cashOut("returned")).word, "returned by the bank");
  assert.deepEqual([said(cashOut("given_back")).word, said(topUp("declined")).word], ["given back", "declined"]);
});

test("the strip: what happened, and what is still to come while it is under way", () => {
  assert.deepEqual(strip(topUp("pending", ["requested"])).ahead, ["charged", "credited"]);
  assert.deepEqual(strip(cashOut("sent", ["requested", "on_hold", "sent"])).ahead, ["paid"]);
  assert.deepEqual(strip(cashOut("unconfirmed", ["requested", "on_hold", "unconfirmed"])).ahead, ["paid"]);
  assert.deepEqual(strip(cashOut("given_back", ["requested", "on_hold", "sent", "given_back"])).ahead, []);
  assert.equal(stepWord(cashOut("paid"), "on_hold"), "on hold");
  assert.equal(stepWord(topUp("pending"), "requested"), "requested");
});

test("when we ask next is the server's time, and only while there is something to ask", () => {
  assert.equal(nextQuestion(cashOut("unconfirmed"), Date.parse(at) - 1000), "We ask the network again at 14:03:22.");
  assert.equal(nextQuestion(cashOut("unconfirmed"), Date.parse(at) + 1), "We're asking the network now.");
  assert.equal(nextQuestion(cashOut("paid")), null);
  assert.deepEqual([isOpen(cashOut("needs_person")), isOpen(topUp("pending"))], [false, true]);
  assert.equal(learned("lookup").word, "lookup");
  assert.equal(learned(null).word, "not yet");
});

test("a cash-out whose hold was refused doesn't say that money is on hold", () => {
  assert.match(explain(cashOut("needs_person", ["requested", "on_hold", "needs_person"])), /stays on hold/);
  assert.match(explain(cashOut("needs_person", ["requested", "needs_person"])), /Nothing was taken/);
});
