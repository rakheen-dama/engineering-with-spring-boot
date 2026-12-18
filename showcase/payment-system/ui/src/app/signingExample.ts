/** What a merchant's server runs (Node 20 or later, nothing to install). dev/signing-example.test.ts runs it against the contract's vectors. */
export const signingExample = (publishableKey: string, origin: string) => `import { createHash, createHmac, randomUUID } from "node:crypto";

const publishableKey = "${publishableKey}";
const secretKey = process.env.COPPERBELL_SECRET_KEY; // yours since onboarding; never in a browser

export function sign(method, target, body = "", idempotencyKey = "",
                     timestamp = String(Math.floor(Date.now() / 1000)), nonce = randomUUID()) {
  const bodyHash = createHash("sha256").update(body).digest("hex");
  const canonical = [timestamp, nonce, method, target, idempotencyKey, bodyHash].join("\\n");
  return {
    "X-Api-Key": publishableKey,
    "X-Timestamp": timestamp,
    "X-Nonce": nonce,
    "X-Signature": "v1=" + createHmac("sha256", secretKey).update(canonical).digest("hex"),
    ...(idempotencyKey && { "Idempotency-Key": idempotencyKey }),
  };
}

// Ask to collect 24.99 dollars. Sign the bytes you send; to retry, sign again with the same key and body.
export function createPayment(orderId) {
  const target = "/v1/payment-intents";
  const body = JSON.stringify({ amount: 2499, currency: "usd", description: orderId });
  return fetch("${origin}" + target, {
    method: "POST",
    headers: { ...sign("POST", target, body, orderId), "Content-Type": "application/json" },
    body,
  });
}
`;
