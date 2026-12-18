import { createHmac } from "node:crypto";

/** Network-Signature (contracts/events.md), over the raw body. checks/support.spec.ts runs it against contracts/vectors. */
export function networkSignature(secret: string, body: string, timestamp = Math.floor(Date.now() / 1000)): string {
  return `t=${timestamp},v1=${createHmac("sha256", secret).update(`${timestamp}.${body}`).digest("hex")}`;
}

/** The same header with one digit of the signature changed. */
export function wrong(signature: string): string {
  const last = signature.at(-1)!;
  return signature.slice(0, -1) + (last === "0" ? "1" : "0");
}
