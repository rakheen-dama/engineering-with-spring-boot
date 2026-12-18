// The card fields' script, on Copperbell's origin (contracts/card-fields.md). On "copperbell:tokenize" from the shop's
// page it encrypts the card with the vault's public key, trades it for a token, and answers with the token only.
const parameters = new URLSearchParams(location.search);
const publishableKey = parameters.get("pk");
const shopOrigin = parameters.get("parent");     // the server has checked it; the browser enforces frame-ancestors

const fields = {
  number: document.getElementById("number"),
  expiry: document.getElementById("expiry"),
  cvc: document.getElementById("cvc"),
};
const problem = document.getElementById("problem");

const answer = (message) => window.parent.postMessage(message, shopOrigin);

window.addEventListener("message", async (event) => {
  if (event.origin !== shopOrigin || event.source !== window.parent || event.data?.type !== "copperbell:tokenize") return;
  const requestId = event.data.requestId;
  try {
    answer({ type: "copperbell:token", requestId, ...(await tokenize(readCard())) });
  } catch (error) {
    // Only our own refusals have a code. Anything else (no network) says nothing about the card.
    const refusal = error instanceof Refusal ? error : new Refusal("unreachable", "Copperbell can't be reached. Try again.");
    mark(refusal.fields, refusal.message);
    answer({ type: "copperbell:error", requestId, code: refusal.code, message: refusal.message });
  }
});

document.getElementById("card").addEventListener("submit", (event) => event.preventDefault());
fields.number.addEventListener("input", () => {
  const digits = fields.number.value.replace(/\D/g, "").slice(0, 19);
  fields.number.value = digits.replace(/(.{4})(?=.)/g, "$1 ");
});
fields.expiry.addEventListener("input", (event) => {
  const digits = fields.expiry.value.replace(/\D/g, "").slice(0, 4);
  const deleting = event.inputType?.startsWith("delete");
  fields.expiry.value = digits.length > 2 || (digits.length === 2 && !deleting)
    ? `${digits.slice(0, 2)} / ${digits.slice(2)}` : digits;
});

answer({ type: "copperbell:ready" });

class Refusal extends Error {
  constructor(code, message, names = []) {
    super(message);
    this.code = code;
    this.fields = names;
  }
}

function readCard() {
  mark([], "");
  const number = fields.number.value.replace(/\s/g, "");
  const expiry = fields.expiry.value.replace(/\D/g, "");
  const cvc = fields.cvc.value.trim();
  if (!/^\d{12,19}$/.test(number)) throw new Refusal("incomplete", "Check the card number.", ["number"]);
  if (!/^(0[1-9]|1[0-2])\d\d$/.test(expiry)) throw new Refusal("incomplete", "Check the expiry date.", ["expiry"]);
  if (!/^\d{3,4}$/.test(cvc)) throw new Refusal("incomplete", "Check the CVC.", ["cvc"]);
  return { number, expMonth: Number(expiry.slice(0, 2)), expYear: 2000 + Number(expiry.slice(2)), cvc };
}

/** The shop's page always gets an answer: past the gateway's own 15 s, both requests are given up, bodies included. */
async function tokenize(card) {
  const deadline = new AbortController();
  const timer = setTimeout(() => deadline.abort(), 20_000);
  try {
    return await tokenFor(card, deadline.signal);
  } finally {
    clearTimeout(timer);
  }
}

async function tokenFor(card, signal) {
  const notNow = (code) => new Refusal(code ?? "unreachable", "Copperbell can't take cards right now. Try again in a moment.");
  const keyResponse = await fetch("key", { cache: "no-store", signal });
  if (!keyResponse.ok) throw notNow();
  const { keyId, jwk, now } = await keyResponse.json();
  const { kty, n, e, alg } = jwk;
  const key = await crypto.subtle.importKey("jwk", { kty, n, e, alg }, { name: "RSA-OAEP", hash: "SHA-256" }, false, ["encrypt"]);
  const plaintext = new TextEncoder().encode(JSON.stringify({ ...card, issuedAt: now }));
  const ciphertext = new Uint8Array(await crypto.subtle.encrypt({ name: "RSA-OAEP" }, key, plaintext));
  const response = await fetch("/v1/tokens", {
    method: "POST",
    signal,
    headers: { "Authorization": `Bearer ${publishableKey}`, "Content-Type": "application/json" },
    body: JSON.stringify({ encryptedCard: { version: 1, keyId, ciphertext: btoa(String.fromCharCode(...ciphertext)) } }),
  });
  const body = await response.json();
  if (response.ok) return { token: body.id, card: body.card };
  if (body.code === "card-invalid") {
    const wrong = (body.errors ?? []).map((error) => error.field).filter((name) => name in fields);
    throw new Refusal("card-invalid", "This card can't be used. Check its details.", wrong);
  }
  if (response.status >= 500) throw notNow(body.code);       // says nothing about the card
  throw new Refusal(body.code ?? "unreachable", "Copperbell couldn't read the card. Try again.");
}

function mark(names, message) {
  for (const [name, input] of Object.entries(fields)) input.setAttribute("aria-invalid", String(names.includes(name)));
  problem.textContent = message;
}
