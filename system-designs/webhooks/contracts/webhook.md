# The webhook request

`POST <endpoint url>`, `Content-Type: application/json`, body = an order event
([`events/order-event.schema.json`](events/order-event.schema.json)), byte for byte as published.

Headers ([Standard Webhooks 1.0](https://github.com/standard-webhooks/standard-webhooks/blob/main/spec/standard-webhooks.md),
`delivery.signing: standard-webhooks`):

| Header | Value |
|---|---|
| `webhook-id` | the event id; the same on every attempt |
| `webhook-timestamp` | this attempt's time, Unix seconds |
| `webhook-signature` | space-separated `v1,<base64(HMAC-SHA256(key, id + "." + timestamp + "." + body))>`, one per current secret; key = base64-decoded part of `whsec_...` |

To verify: recompute over the raw body bytes, compare in constant time, accept if any signature matches any secret
you hold, reject a timestamp outside your tolerance (5 minutes), and process each `webhook-id` once.

Answers:

| Status | Meaning to the sender |
|---|---|
| 2xx | delivered |
| 410 | stop: the endpoint is marked gone and gets nothing more |
| anything else, a 3xx, a timeout (10 s), a refused connection | failed: retried with capped exponential backoff and full jitter, `Retry-After` (seconds) honoured, at most 8 attempts, then dead (replayable from the delivery log) |

Before an endpoint receives events it must echo a challenge: `{"type":"endpoint.verification","challenge":"<uuid>"}`
is answered with `{"challenge":"<uuid>"}` and a 2xx.
