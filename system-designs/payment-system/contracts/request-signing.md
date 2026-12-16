# Request signing (episode 2, `gateway.auth=signed`)

Every merchant request carries four headers:

| Header | Value |
|---|---|
| `X-Api-Key` | the merchant's publishable key (`pk_...`): who is calling |
| `X-Timestamp` | Unix seconds when the request was made |
| `X-Nonce` | a value the merchant never uses twice (a UUID) |
| `X-Signature` | `v1=` + hex HMAC-SHA256, keyed with the secret key (`sk_...`), over the canonical request |

The canonical request is five lines joined by `\n`:

```
<X-Timestamp>
<X-Nonce>
<METHOD>
<path, with ?query if any>
<hex SHA-256 of the body bytes (of the empty string for no body)>
```

The gateway refuses (401) a request whose signature doesn't match, whose timestamp is more than 5 minutes from its
clock, or whose nonce it has seen in the last 10 minutes (kept in Redis, shared by every gateway instance). The secret
key never travels. The scheme follows AWS Signature Version 4 in spirit (a signed canonical request, a 5-minute
window); SigV4 has no nonce, so a request can be replayed within its window there. Stripe does not sign API requests:
it takes the secret key as a bearer token over TLS (the `api-key` option), and signs only webhooks.

Headers other than these are not signed: an `Idempotency-Key` could be changed on the way (README, Known limits).

The card iframe's `POST /v1/tokens` carries only `Authorization: Bearer <pk_...>`: a browser can't keep a secret.
