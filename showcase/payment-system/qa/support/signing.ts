import { createHash, createHmac, randomUUID } from "node:crypto";

// contracts/signing.md. checks/support.spec.ts runs this against contracts/vectors/request-signature.json.

export interface SignedRequest {
  method: string;
  /** Path and query, as sent. */
  target: string;
  headers: Record<string, string>;
  body: string;
}

export interface ToSign {
  method: string;
  target: string;
  body?: string;
  idempotencyKey?: string | null;
  timestamp?: string;
  nonce?: string;
}

export const canonical = (r: Required<Omit<ToSign, "idempotencyKey">> & { idempotencyKey: string | null }) =>
  [r.timestamp, r.nonce, r.method, r.target, r.idempotencyKey ?? "", createHash("sha256").update(r.body).digest("hex")].join("\n");

export function sign(publishableKey: string, secretKey: string, request: ToSign): SignedRequest {
  const full = { body: "", idempotencyKey: null, timestamp: String(Math.floor(Date.now() / 1000)), nonce: randomUUID(), ...request } as Parameters<typeof canonical>[0];
  return {
    method: full.method,
    target: full.target,
    body: full.body,
    headers: {
      "X-Api-Key": publishableKey,
      "X-Timestamp": full.timestamp,
      "X-Nonce": full.nonce,
      "X-Signature": `v1=${createHmac("sha256", secretKey).update(canonical(full)).digest("hex")}`,
      ...(full.idempotencyKey === null ? {} : { "Idempotency-Key": full.idempotencyKey }),
      ...(full.body ? { "Content-Type": "application/json" } : {}),
    },
  };
}
