# Events

## The change stream

`payment-service`'s database → Debezium in Kafka Connect → Kafka. Schema: `events/payment-change.schema.json`.

| | |
|---|---|
| Topics | `payments.public.payment_intents`, `payments.public.transactions`; 3 partitions each, kept 7 days |
| Key | the payment intent's id for both (`{"id": "pi_..."}` / `{"payment_intent_id": "pi_..."}`): a payment's changes of one table are in order in one partition; across the two tables, order by `source.lsn` |
| Value | Debezium's envelope as plain JSON, no schema: `op`, `before`, `after`, `source.lsn`, `source.ts_ms`. `null` (a tombstone after a delete): skip it |
| Delivery | at least once. Store what you make of a change under (table, row id, `source.lsn`), and commit the offset after the database |
| Consumer groups | `reconciliation-service` (both topics), `webhook-service` (intents) |
| Declared by | payment-service, at startup (`PAYMENTS_CREATE_TOPICS`); consumers only read |

**Columns are the contract.** A column of the two tables may be added, never renamed or given another meaning. Ignore the
ones you don't know.

**How many changes a payment makes** (J1 and J7 count them). Each status change is exactly one `UPDATE`, which also sets
whatever else was learnt (card, codes, who settled it), and nothing else touches the rows:

| What happens | Changes, in WAL order |
|---|---|
| created | intent `requires_payment_method` |
| charge started | intent `processing`, transaction `pending` |
| approved | transaction `succeeded`, intent `succeeded` (**5 in all** for a payment that succeeds at once) |
| declined | transaction `failed`, intent `requires_payment_method` with `last_error` |
| no answer, or abandoned | transaction `unknown`; the intent isn't touched |
| canceled | intent `canceled` |

Within one database transaction the order above is the order of the statements.

**Snapshots** (`op: r`): only when the connector has no saved position (the first start, or a slot lost to
`max_slot_wal_keep_size`). reconciliation-service records them and catches up from them (copies, inquiries, journals).
webhook-service ignores them: it can't know what merchants were already told, and prefers silence to a flood.

**The connector** is registered by payment-service: `PUT /connectors/payments/config` at Kafka Connect, idempotent. The
proven config, every key of it checked against the running stack on 2026-12-18:

```json
{
  "connector.class": "io.debezium.connector.postgresql.PostgresConnector",
  "plugin.name": "pgoutput",
  "database.hostname": "postgres", "database.port": "5432", "database.dbname": "payments",
  "database.user": "payments_cdc", "database.password": "${env:PAYMENTS_CDC_PASSWORD}",
  "topic.prefix": "payments", "slot.name": "payments",
  "publication.name": "payments", "publication.autocreate.mode": "disabled",
  "table.include.list": "public.payment_intents,public.transactions",
  "message.key.columns": "public.payment_intents:id;public.transactions:payment_intent_id",
  "topic.creation.default.partitions": "3", "topic.creation.default.replication.factor": "1",
  "poll.interval.ms": "50",
  "heartbeat.interval.ms": "10000",
  "heartbeat.action.query": "UPDATE cdc_heartbeat SET at = now() WHERE id = 1",
  "key.converter": "org.apache.kafka.connect.json.JsonConverter", "key.converter.schemas.enable": "false",
  "value.converter": "org.apache.kafka.connect.json.JsonConverter", "value.converter.schemas.enable": "false"
}
```

Streaming means all of: `GET /connectors/payments/status` says RUNNING for the connector and its task, the slot `payments`
is active in `pg_replication_slots`, and `GET /connectors/payments/offsets` isn't empty. Only that last one protects a
restart from a new snapshot, so the very first start waits for it. A failed task:
`POST /connectors/payments/restart?includeTasks=true&onlyFailed=true`.

## Webhooks

One POST per status change of a payment intent to each of its merchant's endpoints. Body:
`events/webhook-event.schema.json`; an example with its signature: `vectors/webhook-signature.json`.

| Intent is now | Event type |
|---|---|
| `processing` | `payment_intent.processing` |
| `succeeded` | `payment_intent.succeeded` |
| `requires_payment_method`, with `last_error` | `payment_intent.payment_failed` |
| `canceled` | `payment_intent.canceled` |
| `requires_payment_method`, without | none (just created) |

An update that didn't change the status makes no event.

- **The event's id** is `evt_` + the first 24 hex digits of SHA-256 over `<payment intent id>|<source.lsn>`: reading a
  change twice makes the same id, and the delivery is stored once per (event id, endpoint).
- **Headers:** `Copperbell-Signature: t=<Unix seconds>,v1=<lowercase hex HMAC-SHA256>` over `<t>.<body>`, keyed with the
  UTF-8 bytes of the endpoint's whole secret (`whsec_` included); `Copperbell-Event-Id`; `Content-Type: application/json`;
  `User-Agent: Copperbell-Webhooks/1`. Each attempt is signed anew, with its own `t`. Our trace context is not sent.
- **The receiver** recomputes the signature over the raw body, refuses a `t` more than 5 minutes old, and drops ids it
  has seen.
- **Delivery:** at least once, in no promised order. Any 2xx within 5 s is delivered; anything else, a redirect
  included, is a failed attempt. The delay before try *n+1* is random between half and all of `base × 2^(n-1)`, capped:
  12 tries from 5 s, cap 1 h locally; 15 from 30 s, cap 6 h in production. Then `failed`.
