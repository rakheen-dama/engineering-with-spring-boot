# Events

## Money moved: `wallet.movements`

wallet-service → its outbox → Kafka → notification-service. Schema: `events/wallet-movement.schema.json`.

| | |
|---|---|
| Topic | `wallet.movements`, 3 partitions, kept 7 days |
| Key | `userId`, the one person the event is for, so each person's events are in order |
| Value | JSON as in the schema. Ignore fields you don't know |
| Headers | `traceparent`, the trace of the request that moved the money |
| Delivery | at least once, in outbox order. Keep one notification per `movementId` |
| Declared by | wallet-service and notification-service, both in the background and again until Kafka answers (`*_CREATE_TOPICS`), with the same settings: whoever comes first. `wallet.movements.dlt` by notification-service |
| Consumer group | `notification-service`, from the start |

**Every movement makes exactly one event,** written in its own transaction. It is for its owner: who was paid by a transfer, or
who topped up or cashed out. Whoever pays isn't told: they have just pressed the button.

**The relay** (wallet-service, every 200 ms) holds `pg_try_advisory_xact_lock(hashtext('wallet-outbox-relay'))` for one
batch of up to 500 rows in id order. It sends the batch without waiting in between, flushes, marks as sent the rows up to
the first failure, and commits. While Kafka is away it logs one line, and one when it is back; `send` gives up after 2 s.
A row that is sent and then not marked is sent again. The next batch follows at once while one was full.

**An event that can't be read** (no JSON, not the schema's) goes to `wallet.movements.dlt` at once, with its key and value as
they were and a header `reason`, and the partition moves on. Trouble with the database is retried every second for as long as it lasts.

### What people are told

`{amount}` as 12.50. With a note, ` · "{note}"` follows.

| Kind | Text |
|---|---|
| `transfer` | {payer's name} paid you {amount} |
| `top_up` | Your top-up of {amount} has arrived |
| `cash_out_hold` | {amount} is on hold for your cash-out |
| `cash_out_paid` | Your cash-out of {amount} has been paid to your bank |
| `cash_out_given_back` | Your cash-out of {amount} didn't go through; the money is back in your wallet |
| `cash_out_returned` | Your bank sent back {amount}; the money is back in your wallet |

**Order.** Each person's events are in one partition and arrive in the order in which their movements were committed, except that a
batch that partly failed is sent again. People read them sorted by when the money moved (`occurredAt`, when its
transaction began). Two movements that were under way at the same moment may be stored in either order, so a
notification can appear below a newer one that was there already. Nothing is told twice or left out.

## The network's events: `POST /webhooks/payments`

outside-world → gateway → funding-service. Body: `events/network-event.schema.json`.

- **Signature:** `Network-Signature: t=<Unix seconds>,v1=<lowercase hex HMAC-SHA256>` over `<t>.<raw body>`. The key is the
  UTF-8 bytes of `NETWORK_WEBHOOK_SECRET` as it stands. There may be several `v1`, while the network changes its secret:
  one match is enough. Compared in constant time. `t` at most 5 minutes away from our clock. Test vectors:
  `vectors/network-signature.json`. Each attempt is signed anew.
- **The gateway forwards the raw body and `Network-Signature`** as they came, and no identity.
- **An event only says "look now".** funding-service stores its id (`network_events`; a repeat changes nothing), sets the
  top-up's or cash-out's `next_check_at` to now, and answers 204. The worker then asks the network and books what it
  *answers*. So events may come twice, under two ids, late, out of order or never.
- **An event about something that has ended** wakes the worker too: that is how `payout.returned` is heard. An event for a
  reference we don't know is stored and logged once; the comparison with the network finds its money (README, "The books").
- **Delivery:** anything but a 2xx within 10 s is tried again: 8 tries, 1 s apart at first, doubling to 10 s.
