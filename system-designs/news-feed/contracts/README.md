# Contracts

What the services promise each other and their users, as spec files. No shared Java: every service has its own records
for what it sends and receives, so each can change on its own as long as it keeps these.

| File | Owner | Read by |
|---|---|---|
| `openapi/post-service.yaml` | post-service | users (through the gateway); feed-service (`/internal/**`) |
| `openapi/follow-service.yaml` | follow-service | users (through the gateway); feed-service (`/internal/**`) |
| `openapi/feed-service.yaml` | feed-service | users (through the gateway); post-service (`/internal/fanout`, episode 4's ❌ only) |
| `events/post-created.schema.json` | post-service, queue `feed-fanout` | feed-service's workers |
| `events/followed.schema.json` | follow-service, queue `feed-follows` | feed-service's workers |

Both messages carry a W3C `traceparent` as a message attribute, if the request that caused them was traced. feed-service
reads the queues, so it creates them. A third queue, `feed-fanout-chunks`, is feed-service's own business.
