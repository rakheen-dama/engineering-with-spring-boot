# Contracts

What the services promise each other and their clients, as spec files. No shared Java: every service has its own
records for what it sends and receives, so each can change on its own as long as it keeps these.

| File | Owner | Read by |
|---|---|---|
| `openapi/video-service.yaml` | video-service | clients (through the gateway: `/videos/**`); processing-service (`/internal/**`, direct) |
| `openapi/processing-service.yaml` | processing-service | object storage (bucket events) |
| `events/storage-event.schema.json` | object storage (S3 event notification format) | processing-service |
| `events/media.schema.json` | processing-service (what it publishes) | video-service, which stores it and hands it to viewers with URLs |

What clients read from storage and the edge is not ours to specify: S3 presigned uploads and multipart upload
(<https://docs.aws.amazon.com/AmazonS3/latest/userguide/mpuoverview.html>) and HLS (RFC 8216).
