// Two origins for card-frame.spec.ts. 31100: Copperbell's, serving card-vault's real page, script and style with the
// headers of contracts/card-fields.md, and a vault that decrypts with the key of contracts/vectors. 31140: a shop.
import { createServer } from "node:http";
import { constants, createPrivateKey, privateDecrypt } from "node:crypto";
import { readFileSync } from "node:fs";

const app = new URL("../../", import.meta.url);
const elements = new URL("card-vault/src/main/resources/card-vault/elements/", app);
const vector = JSON.parse(readFileSync(new URL("contracts/vectors/encrypted-card.json", app)));
const privateKey = createPrivateKey({ key: Buffer.from(vector.privateKeyPkcs8Base64, "base64"), format: "der", type: "pkcs8" });
const SHOP = "http://127.0.0.1:31140";
const decrypted = [], received = [];

const body = async (request) => { let text = ""; for await (const chunk of request) text += chunk; return text; };
const json = (response, status, value) => { response.writeHead(status, { "Content-Type": "application/json" }); response.end(JSON.stringify(value)); };

createServer(async (request, response) => {
  const url = new URL(request.url, "http://localhost:31100");
  if (url.pathname === "/v1/elements/card.html") {
    const parent = url.searchParams.get("parent");
    if (parent !== SHOP) return json(response, 400, { code: "parent-not-allowed" });
    response.writeHead(200, {
      "Content-Type": "text/html;charset=UTF-8", "Cache-Control": "no-store", "Referrer-Policy": "no-referrer", "X-Content-Type-Options": "nosniff",
      "Content-Security-Policy": `default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors ${parent}`,
    });
    return response.end(readFileSync(new URL("card.html", elements)));
  }
  if (url.pathname === "/v1/elements/card.js" || url.pathname === "/v1/elements/card.css") {
    response.writeHead(200, { "Content-Type": url.pathname.endsWith("js") ? "text/javascript" : "text/css", "X-Content-Type-Options": "nosniff" });
    return response.end(readFileSync(new URL(url.pathname.split("/").pop(), elements)));
  }
  if (url.pathname === "/v1/elements/key") return json(response, 200, { keyId: "key_test", jwk: vector.publicKey, now: 1797580800 });
  if (url.pathname === "/v1/tokens") {
    const { encryptedCard } = JSON.parse(await body(request));
    const card = JSON.parse(privateDecrypt({ key: privateKey, padding: constants.RSA_PKCS1_OAEP_PADDING, oaepHash: "sha256" }, Buffer.from(encryptedCard.ciphertext, "base64")));
    decrypted.push({ authorization: request.headers.authorization, version: encryptedCard.version, keyId: encryptedCard.keyId, card });
    if (card.cvc === "999") return json(response, 422, { code: "card-invalid", errors: [{ field: "cvc", message: "is wrong" }] });
    return json(response, 201, { id: "tok_0123456789abcdefABCDEFgh", object: "token", card: { brand: "visa", last4: card.number.slice(-4), expMonth: card.expMonth, expYear: card.expYear } });
  }
  if (url.pathname === "/decrypted") return json(response, 200, decrypted);
  if (url.pathname === "/sign-in") { response.writeHead(200, { "Set-Cookie": "COPPERBELL_SESSION=secret; HttpOnly; SameSite=Strict; Path=/" }); return response.end("signed in"); }
  response.writeHead(404).end();
}).listen(31100, "localhost");

const page = (url) => `<!doctype html><title>Shop</title>
<iframe id="card" data-testid="card-frame" width="420" height="260" src="http://localhost:31100/v1/elements/card.html?pk=pk_test_demo&parent=${encodeURIComponent(url.searchParams.get("parent") ?? SHOP)}"></iframe>
<iframe id="evil" src="http://localhost:31140/evil"></iframe>
<script>
  const copperbell = "http://localhost:31100", frame = document.getElementById("card");
  window.accepted = []; window.everything = [];
  addEventListener("message", (event) => {
    window.everything.push({ origin: event.origin, data: event.data });
    if (event.origin === copperbell && event.source === frame.contentWindow) window.accepted.push(event.data);
  });
  window.tokenize = (requestId) => frame.contentWindow.postMessage({ type: "copperbell:tokenize", requestId }, copperbell);
</script>`;
const evil = `<!doctype html><script>
  addEventListener("message", () => {                       // told by the test to try both tricks
    parent.frames[0].postMessage({ type: "copperbell:tokenize", requestId: "evil" }, "*");
    parent.postMessage({ type: "copperbell:token", requestId: "forged", token: "tok_forged" }, "*");
  });
</script>`;
createServer(async (request, response) => {
  const url = new URL(request.url, SHOP);
  if (url.pathname === "/received") return json(response, 200, received);
  received.push({ host: request.headers.host, path: request.url, cookie: request.headers.cookie ?? null, body: await body(request) });
  response.writeHead(200, { "Content-Type": "text/html" }).end(url.pathname === "/evil" ? evil : page(url));
}).listen(31140);
