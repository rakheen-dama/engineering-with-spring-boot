import { randomUUID } from "node:crypto";
import { by } from "../support/api";
import { formsIn, freshNumber } from "../support/cards";
import { BASE_URL } from "../support/env";
import { expect, test } from "../support/fixtures";
import { PUBLISHABLE_KEY } from "../support/merchant";
import { PAID } from "../support/shop";
import { attemptTraceId, CHANGE_TOPICS, checkedId, containers, DATABASES, everyRecord, everyRow, logs, sql, trace } from "../support/stack";

// ACCEPTANCE.md J2. The card number goes nowhere but the vault. Every search must also find something known to be there:
// one that looks in the wrong place finds no card number either.

test("J2 the card number goes nowhere but the vault", async ({ demo, operator, merchant, journey, shop }) => {
  const began = new Date();
  const number = freshNumber();
  let payment = "";
  let attempt = "";

  await test.step("1. pay with a number used only here", async () => {
    payment = await shop.open();
    const pressed = await shop.pay(number);
    await expect(shop.result).toHaveText(PAID);
    await by(pressed + 60_000, "its webhooks are delivered", async () => {
      const { items } = await demo.get(`/api/payments/${payment}/webhooks`);
      return items.length === 2 && items.every((d: any) => d.status === "delivered");
    });
    attempt = (await demo.payment(payment)).transactions[0].id;
  });

  await test.step("2. search for it everywhere", async () => {
    const found: string[] = [];
    const blind: string[] = [];
    const search = (where: string, text: string, known: string) => {
      for (const form of formsIn(text, number)) found.push(`${where}: ${form}`);
      if (!text.includes(known)) blind.push(where);
    };

    const requests = (await operator.get(`/api/demo/shop/requests?limit=500&since=${began.toISOString()}`)).items;
    expect(requests.length, "the newest 500 hold them all").toBeLessThan(500);
    const raw = requests.map((r: any) => [r.method, r.path, ...Object.entries(r.headers).flat(), r.body].join("\n")).join("\n");
    search("the shop's requests", raw, payment);

    // Planted in Postgres's log, so that the search of the logs has something to find.
    const marker = `marker-${randomUUID()}`;
    expect(() => sql("payments", `SELECT '${marker}'::int`)).toThrow();
    const names = containers();
    expect(names.length).toBeGreaterThanOrEqual(12);
    const all = names.map((name) => ({ name, text: logs(name, began) }));
    for (const { name, text } of all) search(`the log of ${name}`, text, "");
    expect(all.map((l) => l.text).join("\n"), "the search reads the logs").toContain(marker);

    // The vault knows the attempt, not the payment.
    for (const database of DATABASES) search(`database ${database}`, everyRow(database), database === "vault" ? attempt : payment);
    for (const topic of CHANGE_TOPICS) search(`topic ${topic}`, everyRecord(topic), payment);

    const id = attemptTraceId(attempt);
    const whole = await by(Date.now() + 30_000, "the payment's trace, with the vault's and the network's part", async () => {
      const t = await trace(id);
      return t && ["card-vault", "card-network"].every((s) => t.spans.some((span) => span.service === s)) ? t : null;
    }, 1000);
    search("the payment's trace", whole.text, payment);

    expect(found, "the card number was found").toEqual([]);
    expect(blind, "searches that don't find what is known to be there").toEqual([]);
  });

  await test.step("3. the vault kept the last four digits only", async () => {
    expect(sql("vault", `SELECT last4, number_ciphertext IS NULL, number_nonce IS NULL, erased_at IS NOT NULL FROM cards WHERE reference = '${checkedId(attempt)}'`))
      .toEqual([[number.slice(-4), "t", "t", "t"]]);
  });

  await test.step("4. the API takes no plain card", async () => {
    const before = (await operator.get("/api/demo/network/authorizations")).items[0]?.reference;
    const other = journey.payment(await merchant.createPayment(1500, "J2 plain card"));
    const card = { number: "4242424242424242", expMonth: 12, expYear: 2030, cvc: "123" };
    const charge = await merchant.call("POST", `/v1/payment-intents/${other}/transactions`, { card });
    expect([charge.status, charge.body.code]).toEqual([400, "invalid-request"]);
    const token = await fetch(`${BASE_URL}/v1/tokens`, { method: "POST", headers: { Authorization: `Bearer ${PUBLISHABLE_KEY}`, "Content-Type": "application/json" }, body: JSON.stringify({ card }) });
    expect(token.status).toBe(400);
    expect((await operator.network(other)).items, "the network has seen neither").toEqual([]);
    expect((await operator.get("/api/demo/network/authorizations")).items[0]?.reference).toBe(before);
  });
});
