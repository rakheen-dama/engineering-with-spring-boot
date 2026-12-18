# Signed requests (`/v1`)

A merchant's server signs every request it sends to `/v1`, except the card fields' own (`/v1/tokens`, `/v1/elements/**`,
see `card-fields.md`). The gateway checks the signature; no service behind it does.

| Header | Value |
|---|---|
| `X-Api-Key` | the publishable key (`pk_...`): who is calling |
| `X-Timestamp` | Unix seconds when the request was signed, digits only |
| `X-Nonce` | 8 to 64 characters of `A-Z a-z 0-9 _ -`, never used twice; a UUID will do |
| `X-Signature` | `v1=` + lowercase hex HMAC-SHA256 of the canonical request |
| `Idempotency-Key` | optional, and signed too when sent |

**The HMAC key** is the UTF-8 bytes of the secret key exactly as it was handed out. It is not decoded from hex.

**The canonical request** is six lines joined by `\n`, without one at the end:

```
<X-Timestamp>
<X-Nonce>
<METHOD, upper case>
<path, with ?query if there is one, as sent on the wire>
<Idempotency-Key, or an empty line>
<lowercase hex SHA-256 of the body's bytes; of zero bytes when there is no body>
```

Sign the bytes you send: serialize the body once, hash those bytes and send the same ones.

`vectors/request-signature.json` has three worked requests, with the canonical text and the signature of each. The first:

```
1797580800
5f0c2d7e-8f1b-4a55-9c53-2f4be7c0a911
POST
/v1/payment-intents/pi_0123456789abcdefABCDEFgh/transactions
order-1001-attempt-1
1d7ca5a7d89ef4943812a5936116d0219b64fc9f5712e20b8eb0b7a83662281c
```

with the secret key `0123456789abcdef0123456789abcdef` gives
`v1=d86729d8554d2324db27923b890878aad0de75757217b70c7eafeb63e42ecd26`.

## What the gateway checks, in this order

1. **The path** holds no `%`, `;`, `//` or dot segment: 400 `path-not-plain`. (Stricter than elsewhere: what was signed
   and what is routed must read the same.) The body is at most 64 KB: 413 `body-too-large`.
2. **The four headers** are there, once each, and well formed: 401 `signature-missing`.
3. **The key** belongs to a merchant: 401 `key-unknown`. If payment-service can't be asked: 503 `auth-unavailable`.
4. **The signature** matches, compared in constant time: 401 `signature-mismatch`.
5. **The timestamp** is at most 5 minutes from the gateway's clock, either way: 401 `timestamp-outside-window`.
6. **The nonce** is new: `SET copperbell:nonce:<pk>:<nonce> 1 NX PX <twice the window + 1 s>` in Redis. Taken: 401
   `nonce-reused`. Redis down, slow or full: 503 `auth-unavailable`, never let through.

The nonce comes last, so only a correctly signed request can use one up. A session cookie opens nothing under `/v1`, and
a signature nothing under `/api`.

To retry a request, sign it again (new timestamp, new nonce) with the same `Idempotency-Key` and the same body.
