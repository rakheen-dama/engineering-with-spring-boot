# The card fields

A page on Copperbell's origin, embedded by a shop's checkout page as an iframe. The same-origin policy keeps the shop's
scripts out of it, its script encrypts the card for the vault, and the shop only ever gets a token. Served by card-vault
(`src/main/resources/card-vault/elements/`), through the gateway. Checked in a browser on 2026-12-18 between
`http://localhost:31100` and `http://127.0.0.1:31140` (`README.md`, "Risk checks").

## Embedding it

```
<iframe src="<copperbell-public-url>/v1/elements/card.html?pk=<publishable key>&parent=<the page's own origin>">
```

Both parameters are required, and URL-encoded. `parent` must be one of the vault's `VAULT_SHOP_ORIGINS`, else 400
`parent-not-allowed`. It is checked twice more: the browser refuses to show the frame in any other page
(`frame-ancestors`), and the script talks to no other origin.

Response headers of `card.html`, set by card-vault and **passed through the gateway unchanged**: the dashboard's own
`frame-ancestors 'none'` and `X-Frame-Options: DENY` must not be added to `/v1/elements/**` (a second policy would block
the frame).

```
Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors <parent>
Referrer-Policy: no-referrer
X-Content-Type-Options: nosniff
Cache-Control: no-store
```

So no inline script or style in the page: `card.js` and `card.css` are files.

## Messages

`window.postMessage` with plain objects. Each side names the other's exact origin as the target, never `*`, and ignores a
message whose `event.origin` isn't that origin or whose `event.source` isn't that window.

| Direction | Message | When |
|---|---|---|
| frame → page | `{type: "copperbell:ready"}` | once, when it can take `tokenize`; the page enables Pay |
| page → frame | `{type: "copperbell:tokenize", requestId}` | on Pay. `requestId`: any string the page makes |
| frame → page | `{type: "copperbell:token", requestId, token, card: {brand, last4, expMonth, expYear}}` | the answer |
| frame → page | `{type: "copperbell:error", requestId, code, message}` | or this one |

Exactly one answer per `tokenize`, within 20 s. `code` is the API's (`card-invalid`, `card-too-old`, ...), or `incomplete` (a field is
empty or malformed, nothing was sent), or `unreachable` (no answer from Copperbell). `message` can be shown to the
customer. The frame marks the wrong field itself. No message ever carries a digit of the card beyond `last4`.

A token is good for **one** charge, whatever its outcome: after a decline the page asks for a new one. After a lost
answer it sends the same token and idempotency key again.

## The encrypted card

1. The script gets `GET /v1/elements/key`: `{keyId, jwk, now}`, each time, so `now` is fresh.
2. Plaintext: this JSON, UTF-8, at most 190 bytes (what RSA-OAEP-256 with a 2048-bit key takes; it needs about 92):
   `{"number":"4242424242424242","expMonth":12,"expYear":2030,"cvc":"123","issuedAt":<now>}`
   The number is digits only; the year has four digits; `issuedAt` is the vault's `now`, unchanged, so the customer's
   clock doesn't matter.
3. Encrypt with **RSA-OAEP, SHA-256, MGF1 with SHA-256, empty label** (WebCrypto's `RSA-OAEP` with hash `SHA-256`). In
   Java the parameters must be spelled out, since `OAEPWithSHA-256AndMGF1Padding` alone uses SHA-1 for MGF1:
   `new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)`.
4. `POST /v1/tokens` with `Authorization: Bearer <pk>`:
   `{"encryptedCard":{"version":1,"keyId":"<keyId>","ciphertext":"<standard base64>"}}`

The vault refuses it when it can't be decrypted (400 `card-unreadable`, which says nothing more), when `issuedAt` is more
than 15 minutes ago or more than 1 minute ahead (400 `card-too-old`), and when the card itself is wrong (422
`card-invalid`: the Luhn check, 12 to 19 digits, the expiry, 3 or 4 digits of CVC).

`vectors/encrypted-card.json` holds a throwaway key pair, a plaintext and its ciphertext made with WebCrypto.

WebCrypto exists in secure contexts only: https, or http on `localhost`, `*.localhost` and `127.0.0.1`.

## Test ids

In the frame: `card-number`, `card-expiry`, `card-cvc`. In the shop's page: `pay`, `result` (the customer's message),
`new-order`, `payment-intent` (its text is the `pi_...`), `card-frame` (the iframe).

The shop's three messages, word for word: **"Paid"**, **"Declined, try another card"**, and **"We don't know yet; don't pay
again, we'll update this page"**. "Paying…" while a call is under way.
