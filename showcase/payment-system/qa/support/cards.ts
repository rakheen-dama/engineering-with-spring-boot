import { constants, createPublicKey, publicEncrypt, randomInt, type JsonWebKey } from "node:crypto";

// Test cards, and the encrypted card of contracts/card-fields.md, which a browser makes in the real card fields.

export const APPROVED = "4242424242424242";
export const DECLINED = "4000000000000002";

export function luhn(number: string): boolean {
  const sum = [...number].reverse().reduce((total, digit, i) => {
    const n = Number(digit) * (i % 2 ? 2 : 1);
    return total + (n > 9 ? n - 9 : n);
  }, 0);
  return sum % 10 === 0;
}

/** A valid number nobody has used, that the network approves (it declines 0002 and 9995). */
export function freshNumber(): string {
  for (;;) {
    const start = `4${Array.from({ length: 14 }, () => randomInt(10)).join("")}`;
    const number = Array.from({ length: 10 }, (_, d) => start + d).find(luhn)!;
    if (!/(0002|9995)$/.test(number)) return number;
  }
}

export interface CardKey {
  keyId: string;
  jwk: JsonWebKey;
  now: number;
}

export function encryptCard(number: string, key: CardKey) {
  const plaintext = JSON.stringify({ number, expMonth: 12, expYear: 2030, cvc: "123", issuedAt: key.now });
  const { kty, n, e } = key.jwk;
  // Node uses oaepHash for MGF1 too, as WebCrypto does.
  const ciphertext = publicEncrypt({ key: createPublicKey({ key: { kty, n, e }, format: "jwk" }), padding: constants.RSA_PKCS1_OAEP_PADDING, oaepHash: "sha256" }, Buffer.from(plaintext));
  return { version: 1, keyId: key.keyId, ciphertext: ciphertext.toString("base64") };
}

/** Every way the number could be lying around: plain, in groups of four, and either as the hex a bytea column shows. */
export function forms(number: string): { name: string; text: string }[] {
  const groups = number.match(/.{1,4}/g)!;
  const written = [
    { name: "plain", text: number },
    { name: "grouped with spaces", text: groups.join(" ") },
    { name: "grouped with dashes", text: groups.join("-") },
  ];
  return [...written, ...written.map((f) => ({ name: `${f.name}, as hex`, text: Buffer.from(f.text).toString("hex") }))];
}

/** The forms found, by name: a failure must not print the number. */
export const formsIn = (text: string, number: string) => forms(number).filter((f) => text.includes(f.text)).map((f) => f.name);
