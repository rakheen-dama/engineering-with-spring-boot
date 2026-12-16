# The payment network (stand-in)

The outside world as funding-service sees it: a card processor and bank rails, shaped like Stripe's API. In memory;
`payment-network/` in this design.

## Requests

Every create takes an `Idempotency-Key`. The first answer for a key is kept: a retry gets the same object (as it is
now); the same key with different parameters is a 400 (`idempotency_error`).

| Request | Body | Answer |
|---|---|---|
| `POST /v1/charges` | `{amount, card, reference}` | the charge, `status: processing` |
| `GET /v1/charges/{id}`, `GET /v1/charges?reference=` | | a charge; the charges for one reference |
| `POST /v1/payouts` | `{amount, bankAccount, reference}` | the payout, `status: processing` |
| `GET /v1/payouts/{id}`, `GET /v1/payouts?reference=` | | |

`reference` is funding-service's own id (top-up or payout); events carry it back.

A charge or payout settles after `network.settle-delay`: a charge `succeeded` (or `failed`: the card
`4000000000000002`, or the decline fault), a payout `paid` (or `failed`, with the payout fault).

## Events

`POST {network.webhook-url}` with `{id, type, created, data: {object}}`, types `charge.succeeded`, `charge.failed`,
`payout.paid`, `payout.failed`, and the header `Network-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret,
"t.body")>`. Anything but a 2xx is retried with backoff (doubling from `webhook-backoff`, capped at
`webhook-max-backoff`) up to `webhook-attempts` times.

## Faults (`POST /admin/faults`, counts)

| Fault | Effect on the next … |
|---|---|
| `declineAfterAccept` | charge: accepted, then `failed` |
| `lostReplies` | charge or payout: done, but the reply comes after `lost-reply-delay` (past every caller's timeout) |
| `failPayouts` | payout: `failed` |
| `duplicateEvents` | event: delivered twice, same id |
| `duplicateAsNewEvent` | event: the same change also sent under a second id |
| `dropEvents` | event: never delivered |
| `holdEvents` | event: held until `POST /admin/webhooks/release` |

`GET /admin/totals`: money charged (settled), paid out, and how much is still processing. `GET /admin/events`: every
event delivered (acknowledged).
