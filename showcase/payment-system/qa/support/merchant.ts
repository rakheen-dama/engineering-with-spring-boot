import { test } from "@playwright/test";
import { encryptCard, type CardKey } from "./cards";
import { BASE_URL, secret } from "./env";
import { sign, type SignedRequest } from "./signing";

// A merchant's server: Demo Mugs, with the key the demo shop has too.

export const PUBLISHABLE_KEY = process.env.SHOP_PUBLISHABLE_KEY ?? "pk_test_demo00000000000000000000";

export interface Answer<T = any> {
  status: number;
  body: T;
  traceId: string | null;
}

/** Sends exactly these bytes, as often as asked. */
export async function send(request: SignedRequest): Promise<Answer> {
  const response = await fetch(BASE_URL + request.target, { method: request.method, headers: request.headers, body: request.body || undefined });
  const text = await response.text();
  const traceId = response.headers.get("X-Trace-Id");
  test.info().annotations.push({ type: "api", description: `${request.method} ${request.target} -> ${response.status}${traceId ? ` trace ${traceId}` : ""}` });
  return { status: response.status, body: text ? JSON.parse(text) : null, traceId };
}

export class Merchant {
  prepare(method: string, target: string, body?: unknown, idempotencyKey?: string): SignedRequest {
    return sign(PUBLISHABLE_KEY, secret("SHOP_SECRET_KEY"), { method, target, body: body === undefined ? "" : typeof body === "string" ? body : JSON.stringify(body), idempotencyKey: idempotencyKey ?? null });
  }

  call(method: string, target: string, body?: unknown, idempotencyKey?: string): Promise<Answer> {
    return send(this.prepare(method, target, body, idempotencyKey));
  }

  async createPayment(amount: number, description: string, currency = "usd"): Promise<string> {
    const answer = await this.call("POST", "/v1/payment-intents", { amount, currency, description });
    if (answer.status !== 201) throw new Error(`creating a payment: ${answer.status} ${answer.body?.code}`);
    return answer.body.id;
  }

  prepareCharge(payment: string, token: string, idempotencyKey?: string): SignedRequest {
    return this.prepare("POST", `/v1/payment-intents/${payment}/transactions`, { paymentMethod: token }, idempotencyKey);
  }

  charge(payment: string, token: string, idempotencyKey?: string): Promise<Answer> {
    return send(this.prepareCharge(payment, token, idempotencyKey));
  }

  /** What the card fields do in a customer's browser. */
  async token(number: string): Promise<string> {
    const key = (await (await fetch(`${BASE_URL}/v1/elements/key`)).json()) as CardKey;
    const response = await fetch(`${BASE_URL}/v1/tokens`, {
      method: "POST",
      headers: { Authorization: `Bearer ${PUBLISHABLE_KEY}`, "Content-Type": "application/json" },
      body: JSON.stringify({ encryptedCard: encryptCard(number, key) }),
    });
    const body = (await response.json()) as { id: string; code?: string };
    if (response.status !== 201) throw new Error(`a token: ${response.status} ${body.code}`);
    return body.id;
  }

  /** Creates a payment and charges it; it must succeed within the limit. */
  async pay(amount: number, description: string, number: string, withinMs = 5000): Promise<{ payment: string; attempt: string }> {
    const payment = await this.createPayment(amount, description);
    const token = await this.token(number);
    const started = Date.now();
    const answer = await this.charge(payment, token);
    const took = Date.now() - started;
    if (answer.status !== 201 || answer.body.status !== "succeeded" || took > withinMs) throw new Error(`charging ${payment}: ${answer.status} ${answer.body?.status ?? answer.body?.code} after ${took} ms`);
    return { payment, attempt: answer.body.id };
  }
}
