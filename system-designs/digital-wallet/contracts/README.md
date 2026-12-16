# Contracts

What the services promise each other, as spec files rather than a shared Java module: each service keeps its own
records for what it sends and receives, so each can change on its own as long as it keeps to these.

| File | Between | Kind |
|---|---|---|
| `openapi/wallet-service.yaml` | clients (through the gateway) and funding-service → wallet-service | sync HTTP |
| `openapi/funding-service.yaml` | clients (through the gateway) → funding-service; the network's webhooks | sync HTTP |
| `openapi/notification-service.yaml` | clients → notification-service; wallet-service (episode 6's inline option) | sync HTTP |
| `events/wallet-transaction.schema.json` | wallet-service → notification-service, topic `wallet.transactions` (key: transaction id) | Kafka, via the wallet's outbox |
| `payment-network.md` | funding-service ↔ the payment network (stand-in) | sync HTTP + signed webhooks |

Every POST that moves money takes an `Idempotency-Key`; a retry with the same key and body gets the first answer,
the same key with a different body a 422.
