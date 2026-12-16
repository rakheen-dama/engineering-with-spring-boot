# Contracts

What the services promise each other, merchants and customers' browsers, as spec files. No shared Java: every
service has its own records for what it sends and receives, so each can change on its own as long as it keeps these.

| File | Owner | Read by |
|---|---|---|
| `openapi/payment-service.yaml` | payment-service | merchants' servers (through the gateway); the gateway (credentials, internal); reconciliation-service (resolve, internal) |
| `openapi/card-vault.yaml` | card-vault | customers' browsers, in the card iframe (through the gateway); payment-service (authorize, reverse, internal) |
| `openapi/reconciliation-service.yaml` | reconciliation-service | merchants (history, through the gateway); operators (settlement runs, internal) |
| `openapi/webhook-service.yaml` | webhook-service | merchants (endpoints, through the gateway); payment-service (episode 9's ❌ only, internal) |
| `events/payment-change.schema.json` | payment-service's database, via Debezium; topics `payments.public.payment_intents` and `payments.public.transactions` | reconciliation-service, webhook-service |
| `events/webhook-event.schema.json` | webhook-service | merchants' webhook endpoints |
| `request-signing.md` | the gateway | merchants' servers |
| `network.md` | the card network (stand-in) | card-vault (authorizations, reversals), reconciliation-service (inquiries, settlement files) |

The change stream's schema is the tables' (payment-service's Flyway migrations): renaming a column is a breaking
change for its consumers, which is the price of capturing changes from the WAL instead of publishing events that the
application shapes (an outbox). README "Data ownership".
