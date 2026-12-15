# Contracts

What the services promise each other and the merchants, as spec files. No shared Java: every service has its own
records for what it sends and receives, so each can change on its own as long as it keeps these.

| File | Owner | Read by |
|---|---|---|
| `openapi/orders-service.yaml` | orders-service | merchants (through the gateway) |
| `openapi/subscription-service.yaml` | subscription-service | merchants (gateway); delivery-service (`/internal`, episode 3's ❌ only) |
| `openapi/delivery-service.yaml` | delivery-service | merchants (gateway) |
| `events/order-event.schema.json` | orders-service, topic `orders.events` | delivery-service; and, unchanged, every webhook endpoint |
| `events/endpoint-snapshot.schema.json` | subscription-service, topic `webhook.subscriptions` | delivery-service's replica |
| `webhook.md` | delivery-service | the customer's receiver: headers, signature, status codes |
