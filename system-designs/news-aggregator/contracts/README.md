# Contracts

What the services promise each other, readers and publishers, as spec files. No shared Java: every service has its
own records for what it sends and receives, so each can change on its own as long as it keeps these.

| File | Owner | Read by |
|---|---|---|
| `openapi/feed-service.yaml` | feed-service | readers (through the gateway) |
| `openapi/ingestion-service.yaml` | ingestion-service | publishers' WebSub hubs (through the gateway); operators (`/publishers`, internal) |
| `openapi/media-service.yaml` | media-service | ingestion-service (`POST /thumbnails`, episode 7's ❌ only); readers (`GET /thumbnails/...`, episode 7b's ❌ only) |
| `events/article.schema.json` | ingestion-service, topic `news.articles` | feed-service, media-service |
| `events/thumbnail.schema.json` | media-service, topic `news.thumbnails` | feed-service |

What the services read from publishers is not ours to specify: RSS 2.0 (<https://www.rssboard.org/rss-specification>),
conditional GET (RFC 9110 section 13) and WebSub (<https://www.w3.org/TR/websub/>).
