# Contracts

What the services promise each other, players and readers, as spec files. No shared Java: every service has its
own records for what it sends and receives, so each can change on its own as long as it keeps these.

| File | Owner | Read by |
|---|---|---|
| `openapi/view-ingest.yaml` | view-ingest | players (through the gateway) |
| `openapi/topk-service.yaml` | topk-service | readers (through the gateway) |
| `openapi/counter-service.yaml` | counter-service | topk-service (`/internal/top-k`, episodes 1-2's on-demand and cache-aside options); operators and the contracts (`/internal/stats`, `/internal/explain`). Nothing public: the gateway routes nothing here |
| `events/view.schema.json` | view-ingest, topic `views` | counter-service |
| `events/snapshot.schema.json` | counter-service, topic `topk.snapshots` | topk-service |
