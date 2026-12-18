import { randomUUID } from "node:crypto";
import { APPROVED } from "../support/cards";
import { expect, test } from "../support/fixtures";
import { send } from "../support/merchant";
import { PAID } from "../support/shop";

// ACCEPTANCE.md J3. The same request, twice.

test("J3 the same request, twice", async ({ demo, operator, merchant, journey, shop }) => {
  const key = `j3-${randomUUID()}`;

  await test.step("1. a retry with the same key gets the same attempt", async () => {
    const payment = journey.payment(await merchant.createPayment(2100, "J3 retry"));
    const token = await merchant.token(APPROVED);
    const first = await merchant.charge(payment, token, key);
    const again = await merchant.charge(payment, token, key);
    expect([first.status, again.status]).toEqual([201, 201]);
    expect(first.body.status).toBe("succeeded");
    expect(again.body.id).toBe(first.body.id);
    expect(await operator.approvals(payment)).toBe(1);
  });

  await test.step("2. the key is no good for another payment", async () => {
    const payment = journey.payment(await merchant.createPayment(2200, "J3 reused key"));
    const refused = await merchant.charge(payment, await merchant.token(APPROVED), key);
    expect([refused.status, refused.body.code]).toEqual([422, "idempotency-key-reused"]);
    expect((await demo.payment(payment)).transactions).toEqual([]);
  });

  await test.step("3. a captured request is worth nothing", async () => {
    const payment = journey.payment(await merchant.createPayment(2300, "J3 captured"));
    const captured = merchant.prepareCharge(payment, await merchant.token(APPROVED), `j3-${randomUUID()}`);
    expect((await send(captured)).status).toBe(201);
    const replayed = await send(captured);
    const otherBody = await send({ ...captured, body: JSON.stringify({ paymentMethod: await merchant.token(APPROVED) }) });
    const otherKey = await send({ ...captured, headers: { ...captured.headers, "Idempotency-Key": `j3-${randomUUID()}` } });
    expect([replayed, otherBody, otherKey].map((a) => [a.status, a.body.code])).toEqual([[401, "nonce-reused"], [401, "signature-mismatch"], [401, "signature-mismatch"]]);
    expect(await operator.approvals(payment)).toBe(1);
  });

  await test.step("4. two charges at the same moment", async () => {
    const payment = journey.payment(await merchant.createPayment(2400, "J3 at once"));
    const charges = [await merchant.token(APPROVED), await merchant.token(APPROVED)].map((token) => merchant.prepareCharge(payment, token));
    const answers = await Promise.all(charges.map(send));
    expect(answers.map((a) => a.status).sort()).toEqual([201, 409]);
    expect(answers.find((a) => a.status === 409)!.body.code).toBe("payment-not-awaiting-card");
    expect(await operator.approvals(payment)).toBe(1);
  });

  await test.step("5. the shop's answer is lost, and the customer presses Pay again", async () => {
    const payment = await shop.open();
    let dropped = 0;
    await shop.page.route("**/orders/*/pay", async (route) => {
      await route.fetch(); // the server has answered
      dropped++;
      await route.abort("connectionreset");
    }, { times: 1 });
    await shop.pay(APPROVED);
    await expect.poll(() => dropped).toBe(1);
    await shop.pressPay();
    await expect(shop.result).toHaveText(PAID);
    expect((await demo.payment(payment)).transactions).toHaveLength(1);
    expect(await operator.approvals(payment)).toBe(1);
  });
});
