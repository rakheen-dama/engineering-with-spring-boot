import { constants, createPrivateKey, privateDecrypt } from "node:crypto";
import { chmodSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { expect, test } from "@playwright/test";
import { by } from "../support/api";
import { encryptCard, forms, formsIn, freshNumber, luhn } from "../support/cards";
import { Dashboard, findRow, type } from "../support/dashboard";
import { parseEnv } from "../support/env";
import { sign } from "../support/signing";
import { attemptTraceId, CHANGE_TOPICS, checkedId, everyRecord, group, logs, parseOffsets, parseTrace, sql, traceIdOf } from "../support/stack";

const vector = (name: string) => JSON.parse(readFileSync(path.resolve(import.meta.dirname, "../../contracts/vectors", name), "utf8"));
const MOCK = "http://localhost:31191";

test("signing gives the vector's signatures", () => {
  const v = vector("request-signature.json");
  for (const r of v.requests) {
    const signed = sign(v.publishableKey, v.secretKey, { method: r.method, target: r.target, body: r.body, idempotencyKey: r.idempotencyKey, timestamp: r.timestamp, nonce: r.nonce });
    expect(signed.headers["X-Signature"], r.name).toBe(r.signature);
    expect(signed.headers["Idempotency-Key"], r.name).toBe(r.idempotencyKey ?? undefined);
  }
  const twice = [1, 2].map(() => sign("pk", "secret", { method: "GET", target: "/v1/balance" }).headers["X-Nonce"]);
  expect(twice[0]).not.toBe(twice[1]);
});

test("an encrypted card is one the vault can read", () => {
  const v = vector("encrypted-card.json");
  const card = encryptCard("4242424242424242", { keyId: "key_test", jwk: v.publicKey, now: 1797580800 });
  const key = createPrivateKey({ key: Buffer.from(v.privateKeyPkcs8Base64, "base64"), format: "der", type: "pkcs8" });
  const read = (ciphertext: string) => privateDecrypt({ key, padding: constants.RSA_PKCS1_OAEP_PADDING, oaepHash: "sha256" }, Buffer.from(ciphertext, "base64")).toString();
  expect(read(card.ciphertext)).toBe(v.plaintext);
  expect(read(v.request.encryptedCard.ciphertext), "and WebCrypto's is read the same way").toBe(v.plaintext);
});

test("fresh numbers are valid, approved and different", () => {
  expect([luhn("4242424242424242"), luhn("4000000000000002"), luhn("4242424242424241")]).toEqual([true, true, false]);
  const numbers = Array.from({ length: 500 }, freshNumber);
  expect(numbers.every((n) => /^4\d{15}$/.test(n) && luhn(n) && !/(0002|9995)$/.test(n))).toBe(true);
  expect(new Set(numbers).size).toBe(500);
});

test("the search finds a number in every form, and names the form without the number", () => {
  const number = "4929123456781236";
  for (const form of forms(number)) expect(formsIn(`before ${form.text} after`, number)).toContain(form.name);
  expect(formsIn(`INSERT INTO cards VALUES ('\\x${Buffer.from(`{"number":"${number}"}`).toString("hex")}')`, number)).toEqual(["plain, as hex"]);
  expect(formsIn("last four 1236, 4929 1234", number)).toEqual([]);
});

test("a group's offsets are read by their header", () => {
  const output = `
Consumer group 'reconciliation-service' has no active members.

GROUP                  TOPIC                           PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG   CONSUMER-ID  HOST  CLIENT-ID
reconciliation-service payments.public.payment_intents 0          12              15              3     -            -     -
reconciliation-service payments.public.transactions    2          -               4               -     -            -     -
reconciliation-service something.else                  0          0               99              99    -            -     -
`;
  expect(parseOffsets(output, CHANGE_TOPICS)).toEqual({ partitions: 2, lag: 3, unknown: 1 });
  expect(parseOffsets("Error: group does not exist", CHANGE_TOPICS).partitions).toBe(0);
});

test("a trace is read from Jaeger's OTLP, and its id from a traceparent", () => {
  const text = JSON.stringify({ result: { resourceSpans: [{ resource: { attributes: [{ key: "service.name", value: { stringValue: "card-network" } }] }, scopeSpans: [{ spans: [{ name: "http get /inquiries/{reference}", attributes: [{ key: "http.url", value: { stringValue: "/inquiries/tx_1" } }] }] }] }] } });
  expect(parseTrace(text).spans).toEqual([{ service: "card-network", name: "http get /inquiries/{reference}", attributes: { "http.url": "/inquiries/tx_1" } }]);
  expect(traceIdOf("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01")).toBe("0af7651916cd43dd8448eb211c80319c");
  expect(() => traceIdOf("")).toThrow("not a traceparent");
});

test("only ids go into SQL, and .env is read as it is written", () => {
  expect(checkedId("pi_0123456789abcdefABCDEFgh")).toBe("pi_0123456789abcdefABCDEFgh");
  expect(() => checkedId("pi_1'; DROP TABLE x")).toThrow("not an id");
  expect(parseEnv("# A=1\nB_C=x=y\n\n# D=\nE=")).toEqual({ B_C: "x=y", E: "" });
});

test("by(): the answer has to be there by the deadline", async () => {
  let asked = 0;
  expect(await by(Date.now() + 2000, "the third answer", async () => (++asked === 3 ? "yes" : null), 10)).toBe("yes");
  await expect(by(Date.now() + 100, "nothing", async () => null, 10)).rejects.toThrow("not in time");
  await expect(by(Date.now() + 50, "a late answer", () => new Promise<string>((r) => setTimeout(() => r("late"), 120)), 10)).rejects.toThrow("not in time");
  await expect(by(Date.now() + 100, "an error", async () => { throw new Error("502"); }, 10)).rejects.toThrow("last error: Error: 502");
});

test("docker is called by the contract's names, with a small heap for Kafka's tools", () => {
  // A docker that only writes down how it was called.
  const bin = test.info().outputPath("bin");
  const calls = path.join(bin, "calls.txt");
  mkdirSync(bin, { recursive: true });
  writeFileSync(path.join(bin, "docker"), `#!/bin/sh
printf '%s\\n' "$*" >> '${calls}'
case "$*" in
  *psql*) echo '00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01' ;;
  *refused*--reset-offsets*) echo 'Error: Assignments can only be reset if the group is inactive' >&2; exit 1 ;;
  *--reset-offsets*) echo "g ${CHANGE_TOPICS.join(" 0 0\ng ")} 0 0" ;;
  *logs*) echo to-stdout; echo to-stderr >&2 ;;
  *console-consumer*) echo record; echo 'TimeoutException' >&2; exit 1 ;;
esac
`);
  chmodSync(path.join(bin, "docker"), 0o755);
  const before = process.env.PATH;
  process.env.PATH = `${bin}:${before}`;
  try {
    expect(attemptTraceId("tx_0123456789abcdefABCDEFgh")).toBe("0af7651916cd43dd8448eb211c80319c");
    expect(sql("vault", "SELECT 1")).toHaveLength(1);
    expect(logs("showcase-payment-system-gateway-1", new Date(0))).toBe("to-stdout\nto-stderr\n");
    expect(everyRecord(CHANGE_TOPICS[0])).toBe("record\n");
    group.rewind("reconciliation-service");
    expect(() => group.rewind("refused")).toThrow("wasn't rewound");
  } finally {
    process.env.PATH = before;
  }
  const called = readFileSync(calls, "utf8");
  expect(called).toContain("exec showcase-payment-system-postgres-1 psql -U postgres -d vault");
  expect(called).toContain("logs --since 1970-01-01T00:00:00.000Z showcase-payment-system-gateway-1");
  expect(called).toContain("exec -e KAFKA_HEAP_OPTS=-Xmx128m showcase-payment-system-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:9092 --group reconciliation-service --reset-offsets --to-earliest --topic payments.public.payment_intents --topic payments.public.transactions --execute");
});

test("the dashboard's API client signs in, sends the CSRF token and reads every page", async ({ playwright }) => {
  const request = await playwright.request.newContext({ baseURL: MOCK });
  const demo = new Dashboard(request, "demo");
  await demo.call("POST", "/__mock/reset", {});
  await demo.signIn("demo");
  const all = await demo.all("/api/payments");
  expect(all).toHaveLength(28);
  expect(new Set(all.map((p) => p.id)).size).toBe(28);
  const { id } = await demo.post("/__mock/create", { amount: 2499 });
  expect((await demo.post(`/api/payments/${id}/cancel`)).status).toBe("canceled");
  expect(await demo.history(id)).toEqual(["payment_intent requires_payment_method", "payment_intent canceled"]);
  await request.dispose();
});

test("a row is found on a later page, and typing works on React's fields", async ({ page }) => {
  await page.goto(MOCK);
  await type(page.getByTestId("username"), "demo");
  await type(page.getByTestId("password"), "demo");
  await page.getByTestId("sign-in").click();
  const rows = page.getByTestId("payment-row");
  await expect(rows).toHaveCount(25);
  const last = (await page.evaluate(async () => (await (await fetch("/api/payments?limit=100")).json()).items.at(-1).id)) as string;
  await findRow(page, rows, page.locator(`[data-payment-id="${last}"]`), "payments");
  await expect(page.getByTestId("payments-page")).toHaveText("page 2");
  await expect(findRow(page, rows, page.locator('[data-payment-id="none"]'), "payments")).rejects.toThrow("on none of");
});
