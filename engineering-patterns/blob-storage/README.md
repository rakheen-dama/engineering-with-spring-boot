# Blob storage: handling large file uploads

> Status: 🧪 6 episodes written, build green. `knownBroken` fails in exactly one
> class (`DirectNaiveServerLearnsOfUploadTest`). No load tests yet, so nothing below
> claims a performance number.

## The problem

Users upload files (images, documents, videos) to the application. The simplest
design sends every byte through the application server: the client POSTs a
multipart form, and the server streams it on to object storage.

That puts the server in the data path. Every upload uses the server's network
bandwidth twice (in from the client, out to storage) and keeps a request open
for as long as the slowest client takes to send its file. How much that costs at
scale is what the load tests for this module will measure; see
[Results](#results).

The alternative is to let clients upload straight to storage with a presigned
URL. That takes the server out of the data path, and creates a new problem: the
server no longer sees the upload happen, so its database and the storage bucket
can disagree.

## The naive version

[`ProxyUploadStrategy`](src/main/java/com/engineeringwithspringboot/blobstorage/strategy/ProxyUploadStrategy.java)
creates a metadata record, then the server streams the bytes to storage on the
client's behalf. It is correct; its cost is that every byte crosses the server.

## The broken version

[`DirectNaiveUploadStrategy`](src/main/java/com/engineeringwithspringboot/blobstorage/strategy/DirectNaiveUploadStrategy.java)
is the direct upload most people write first, and it looks complete: save a
`PENDING` record, return a presigned URL, and let the client call
`PUT /files/{id}/complete` once its upload finishes. The server checks storage,
compares sizes, and marks the record `COMPLETED`.

It passes every rule in `UploadContractTest`, because that contract assumes a
well-behaved client. The flaw is that the callback is the **only** way the server
hears about the upload. Clients are not well behaved:

| Time | Client | Storage | Server's database |
|------|--------|---------|-------------------|
| t0 | `POST /files/initiate` | | record `PENDING` |
| t1 | `PUT` bytes to the presigned URL | object stored | `PENDING` |
| t2 | tab closed / app crashed / network dropped | object stored | `PENDING` |
| t2 + 15 s | (gone) | object stored | still `PENDING`: no download link, no quota, no "upload done" |
| t0 + 1 h | | object stored | the reconciliation sweep finally completes it |

The file is safely in storage, yet for an hour the system says it does not exist.
`DirectNaiveServerLearnsOfUploadTest` shows it: the client uploads and walks away,
and after 15 seconds the record is still `PENDING`.

## The fix: let storage tell the server

[`DirectEventedUploadStrategy`](src/main/java/com/engineeringwithspringboot/blobstorage/strategy/DirectEventedUploadStrategy.java)
keeps the same initiate step, but puts the object under `evented/`, a prefix the
bucket is subscribed to (`PutBucketNotificationConfiguration`, event
`s3:ObjectCreated:*`). When the `PUT` lands, the storage server itself POSTs an
event to [`/storage-events`](src/main/java/com/engineeringwithspringboot/blobstorage/web/StorageEventController.java),
and the app settles the record by storage key through the same
`FileService.completeUpload` everyone else uses.

| Time | Client | Storage | Server's database |
|------|--------|---------|-------------------|
| t0 | `POST /files/initiate?strategy=direct-evented` | | record `PENDING` |
| t1 | `PUT` bytes | object stored, event queued | `PENDING` |
| t1 + a few s | (gone) | `POST /storage-events` | `COMPLETED`, size checked against storage |
| later | late `PUT /files/{id}/complete`, if it comes | | unchanged (`AlreadyCompleted`) |

Why it is safe:

- **The webhook is authenticated.** RustFS sends `Authorization: Bearer <token>`;
  the app compares it in constant time with `storage.events.token` and answers
  `401` otherwise.
- **The event is a hint, not proof.** The app reads only the object key from it.
  `completeUpload` re-checks existence and size in storage and only moves a
  `PENDING` record (a conditional `UPDATE … WHERE status = 'PENDING'`), so forged,
  duplicate and late events, and a client callback racing the event, all end in
  the same single state change.
- **The client callback still works** and is a harmless duplicate. When the event
  wins, the client gets `AlreadyCompleted`; the API answers `200` either way.

What it costs: one more moving part. Storage must be able to reach the app, and
events can still be missed (app down past RustFS's retries, misconfigured
target), so the reconciliation sweep (episode 4) stays as the safety net.

Why a separate prefix? So `direct-naive` stays honestly naive while both
strategies run in one app: storage only reports keys under `evented/`.

## See it fail

```bash
# The naive direct upload: a client that never calls back leaves the record PENDING.
./gradlew :engineering-patterns:blob-storage:knownBroken

# All the working strategies.
./gradlew :engineering-patterns:blob-storage:test
```

## Episode roadmap

| # | Episode | Strategy | What it proves | Status |
|---|---------|----------|----------------|--------|
| 1 | Proxy upload | `proxy` | Correct, but every byte crosses the server | ✅ |
| 2 | Direct naive | `direct-naive` | PENDING record + presigned URL + client callback. Correct when the client calls back; when it doesn't, the record stays PENDING | ❌ known-broken |
| 3 | Direct, evented | `direct-evented` | Same initiate step; RustFS sends an `s3:ObjectCreated` event and the server settles the record itself. Size is still checked against storage, and the URL only accepts the declared Content-Type | ✅ |
| 4 | Reconciliation | — | A scheduled sweep settles uploads nobody reported (lost events, naive clients), then runs an orphan scan: objects and open multipart uploads whose record is FAILED or missing are deleted. Status changes are conditional `UPDATE … WHERE status = 'PENDING'`, so the sweep, events and late clients cannot overwrite each other | ✅ |
| 5 | Multipart upload | `multipart` | Large files are split into 5 MB parts, each with its own presigned URL, and reassembled in order | ✅ |
| 6 | Signed downloads | — | Presigned GET URLs, so downloads skip the server too | ✅ |

### Why the sweep waits an hour

A record is only judged once it is older than `reconciliation.stale-after`
(default 1 hour). That must be longer than the 15-minute lifetime of an upload
URL: once the URL has expired the client cannot send more bytes, so a record the
sweep fails really was abandoned. The app refuses to start if it is configured
otherwise.

## Contract tests

[`UploadContractTest`](src/test/java/com/engineeringwithspringboot/blobstorage/UploadContractTest.java)
holds the rules every strategy must meet when the client behaves. Each strategy
gets a subclass. `direct-evented` runs it with a real web server and real RustFS
events, so the event and the client's callback race exactly as in production.

The rules check the database and storage, not which caller settled the file
first: when the event wins, the client's callback gets `AlreadyCompleted`, and
that is as correct as `Completed`. (An earlier version required the callback to
return `Completed`, which only holds when nothing else can settle a file. We
replaced that return-value check with checks on database state, which are
stricter where it matters.)

| Rule | What it asserts |
|------|-----------------|
| Upload produces correct state | After upload + callback: status COMPLETED, size matches, the stored bytes match; the callback sees `Completed` or `AlreadyCompleted` |
| Idempotent completion | A second `completeUpload` returns `AlreadyCompleted` and writes nothing (`updated_at` unchanged) |
| Concurrent uploads succeed | 50 concurrent uploads: no errors, and all 50 records are COMPLETED with the right size |

[`ServerLearnsOfUploadContractTest`](src/test/java/com/engineeringwithspringboot/blobstorage/ServerLearnsOfUploadContractTest.java)
holds the rule the first contract cannot check: the server records an upload
without a client callback. It runs with a real web server and real RustFS events,
and asserts on database state.

| Rule | What it asserts | `direct-naive` | `direct-evented` |
|------|-----------------|----------------|------------------|
| Client uploads, never calls back | Within 15 s the record is COMPLETED with the right size | ❌ stays PENDING | ✅ |
| Late callback, duplicate event | The late callback returns `AlreadyCompleted`; a redelivered event is acknowledged and changes nothing | ❌ (never completes) | ✅ |

`DirectEventedServerLearnsOfUploadTest` adds two `direct-evented`-only rules: an
oversized upload is failed and deleted without a callback, and an upload whose
bytes never arrive stays PENDING for the sweep (events never settle what isn't
there). The second rule is not in the shared contract because `direct-naive`
passes it trivially, and every test in the known-broken class should fail.

Rejecting an oversized upload takes two steps, in this order:

1. **Mark the record FAILED.** The update is conditional (`WHERE status =
   'PENDING'`), so exactly one caller wins it. A caller that loses re-reads the
   record instead of acting on its own measurement, and nobody can complete the
   record afterwards. A COMPLETED record therefore always has its object.
2. **Delete the object.** If the delete fails, or the app dies before it, the
   caller is still told the upload failed; the object is left for the sweep.

Deleting first would leave a gap the other way round: another caller could
complete the record between the delete and the status update, leaving a
COMPLETED record with no object.

A FAILED record can still end up with an object under its key: a delete that
failed, a crash between failing the record and deleting, or an upload that lands
later (a presigned PUT admitted just before its URL expired can keep streaming).
Rather than track per record whether its key is clean, which goes stale the
moment such a write lands, the sweep asks storage. Its second pass is an
**orphan scan**: it lists every object and open multipart upload under the upload
prefixes (`uploads/`, `evented/`) and deletes or aborts each one whose record is
FAILED or missing. FAILED is final and keys are unique per record, so that
decision cannot be overtaken; objects of PENDING and COMPLETED records are kept.
Whatever leaves an object behind, the next sweep finds it, so there is no upload
duration to assume and no flag to race.

Two guards:

- **Minimum age.** The scan never touches anything younger than
  `reconciliation.orphan-min-age` (1 h), whatever its record says. It is a safety
  margin, not something correctness depends on.
- **Per-item isolation.** Each record in the first pass, and each object or upload
  in the scan, is handled on its own: one that throws is left for the next sweep
  and does not hold up the others.

The cost is a listing of the upload prefixes on every sweep. That is fine at this
module's scale; a large bucket would read a daily S3 Inventory report instead of
listing live.

Writes that go through the server are checked as well. Presigned URLs expire,
but proxy uploads don't, so `uploadBytes` enforces the same window (the record
must be PENDING and younger than the URL lifetime). A proxy upload or a multipart
completion that passed its check but lands after the sweep failed the record
re-reads the record after writing, tells the caller, and deletes what it wrote.
If that delete fails, the orphan scan removes the object on the next sweep.

| Test | Breaks |
|------|--------|
| `OversizedRejectionTest` | the delete fails; another caller completes the record just after the delete; the client uploads again after the record failed |
| `ReconciliationIsolationTest` | an object that will not delete; a record that cannot be marked failed |
| `OrphanScanTest` | an object that appears after a sweep already cleaned the key; an object with no record; objects of PENDING and COMPLETED records (kept); an orphan younger than the minimum age (kept) |
| `LateServerWriteTest` | a multipart completion that commits after the sweep failed the record; a late proxy upload whose own delete fails |
| `ProxyUploadWindowTest` | a proxy upload still in flight while the sweep fails the record; a proxy upload to a FAILED record; a proxy upload after the window |
| `DirectEventedServerLearnsOfUploadTest` | the single-upload case on the event path (it waits for the delete, which follows the status update) |

Other tests:

| Test | What it asserts |
|------|-----------------|
| `StorageEventWebhookTest` | No token or a wrong token: `401` and nothing changes; the right token completes the upload; an event for bytes that never arrived changes nothing; other event types and unknown keys get `204`; malformed bodies get `400` |
| `StorageSignatureTest` | The storage server really verifies signatures: a tampered signature and an unsigned PUT both get `403`, so the Content-Type test below cannot pass vacuously |
| `DirectNaiveUploadStrategyTest` | An upload larger than declared is rejected and deleted; a PUT with a different Content-Type is refused by storage |
| `DirectEventedServerLearnsOfUploadTest` | An oversized upload is rejected through the event path too, with no client callback |
| `ReconciliationRaceTest` | A file the client completes while the sweep is checking it stays COMPLETED (the sweep's write updates 0 rows) |
| `ReconciliationServiceTest` | Orphaned uploads are completed, never-uploaded ones failed, recent ones left alone, abandoned multipart parts aborted (in the cleanup pass) |
| `MultipartUploadStrategyTest` | An 11 MB file goes up as 3 parts and comes back byte for byte |
| `DownloadTest` | Presigned GET URLs serve the uploaded bytes; no URL for a file that is not uploaded |

## Results

Load tests are not written yet. The numbers will come from k6 runs in this repo,
with the hardware noted.

| Strategy | Throughput (uploads/s) | p99 latency | Server bytes in/out | Notes |
|----------|------------------------|-------------|---------------------|-------|
| `proxy` | | | | |
| `direct-naive` | | | | |
| `direct-evented` | | | | |
| `multipart` | | | | |

## API

| Method | Path | Description |
|--------|------|-------------|
| `POST` | `/files?strategy=proxy&userId=` | Proxy upload (multipart form field `file`) |
| `POST` | `/files/initiate?strategy=&userId=&fileName=&contentType=&sizeBytes=` | Start a `direct-naive`, `direct-evented` or `multipart` upload. Direct uploads must PUT with the returned `contentType` |
| `PUT` | `/files/{id}/complete` | Confirm a direct upload. `200` completed (also when an event already did it), `202` not uploaded yet, `422` rejected (e.g. size mismatch) |
| `PUT` | `/files/{id}/multipart/complete` | Body `{"uploadId": "...", "parts": [{"partNumber": 1, "etag": "..."}]}`. Assembles the parts, then completes |
| `GET` | `/files/{id}` | File metadata |
| `GET` | `/files/{id}/download?ttlMinutes=` | Presigned download URL, valid 1–60 minutes. `409` if the file is not uploaded |
| `POST` | `/storage-events` | Called by the storage server, not by clients. Header `Authorization: Bearer <storage.events.token>`, S3-style event JSON body. `204` handled (including keys with no record and event types the app ignores), `400` unreadable body, `401` missing or wrong token |

## Infrastructure

- **S3-compatible storage: [RustFS](https://github.com/rustfs/rustfs)**, pinned to
  `rustfs/rustfs:1.0.7`. Tests start it with a Testcontainers `GenericContainer`
  (credentials `RUSTFS_ACCESS_KEY` / `RUSTFS_SECRET_KEY`, console off with
  `RUSTFS_CONSOLE_ENABLE=false`, ready when `GET /health/ready` returns `200`);
  `bootRun` uses the `rustfs` service in the root `compose.yaml`. The S3 API is on
  port 9000 and path-style addressing works out of the box.
- **Bucket events**: RustFS supports MinIO-style notification targets. This module
  uses a webhook target configured by environment variables
  (`RUSTFS_NOTIFY_ENABLE=true`, `RUSTFS_NOTIFY_WEBHOOK_ENABLE_APP=on`,
  `RUSTFS_NOTIFY_WEBHOOK_ENDPOINT_APP`, `RUSTFS_NOTIFY_WEBHOOK_AUTH_TOKEN_APP`),
  which RustFS names `arn:rustfs:sqs:us-east-1:app:webhook`. On startup the app
  subscribes its bucket to that ARN for `s3:ObjectCreated:*` under `evented/`
  (`storage.events.target-arn`; blank turns it off). Things we hit:
  - RustFS refuses to call private or loopback addresses unless the exact origin
    is listed in `RUSTFS_OUTBOUND_ALLOW_ORIGINS`, which it reads once at startup.
  - It probes the webhook's origin with `HEAD /` (any HTTP answer counts as up) and
    sends events as `POST` with `Authorization: Bearer <token>`.
  - Events go through an on-disk queue (by default under `/data/.rustfs/events`)
    and are retried with backoff when the app is unreachable. On Docker Desktop on
    an Apple Silicon Mac we saw them arrive in batches about 5 s apart, and an
    event queued while the receiver was down was delivered once it came back. That is not a guarantee against
    every outage, which is why the sweep stays.
  - In tests the app runs on a random port, but the allowed origin is fixed when
    RustFS starts. So RustFS always calls `http://host.testcontainers.internal:18080`,
    and once the web server is up `Testcontainers.exposeHostPorts(Map.of(appPort, 18080))`
    tunnels that port to the app (`TestcontainersConfiguration.ExposeAppToStorage`).
  - Reported upstream, not seen here: ListMultipartUploads may return
    `NoSuchKey` under concurrent create/abort on multi-node clusters.
- **PostgreSQL 18**: file metadata.

## Further reading

- [Hello Interview: Large Blobs](https://www.hellointerview.com/learn/system-design/patterns/large-blobs)
- [Amazon S3: uploading objects with presigned URLs](https://docs.aws.amazon.com/AmazonS3/latest/userguide/PresignedUrlUploadObject.html)
- [Amazon S3: event notifications](https://docs.aws.amazon.com/AmazonS3/latest/userguide/EventNotifications.html)
  and the [event message structure](https://docs.aws.amazon.com/AmazonS3/latest/userguide/notification-content-structure.html)
  (the object key is URL-encoded)
- [Amazon S3: multipart upload overview](https://docs.aws.amazon.com/AmazonS3/latest/userguide/mpuoverview.html)
- [Amazon S3: aborting incomplete multipart uploads](https://docs.aws.amazon.com/AmazonS3/latest/userguide/abort-mpu.html)
- RustFS source at the 1.0.7 image revision
  ([`03c8a17`](https://github.com/rustfs/rustfs/tree/03c8a1733d57a6ffc3095f63f765d396f5d04a3a)):
  [outbound connection policy](https://github.com/rustfs/rustfs/blob/03c8a1733d57a6ffc3095f63f765d396f5d04a3a/docs/operations/outbound-connection-policy.md),
  [webhook target](https://github.com/rustfs/rustfs/blob/03c8a1733d57a6ffc3095f63f765d396f5d04a3a/crates/targets/src/target/webhook.rs),
  [webhook settings and env vars](https://github.com/rustfs/rustfs/blob/03c8a1733d57a6ffc3095f63f765d396f5d04a3a/crates/config/src/notify/webhook.rs),
  [replay and retry](https://github.com/rustfs/rustfs/blob/03c8a1733d57a6ffc3095f63f765d396f5d04a3a/crates/targets/src/runtime/mod.rs),
  [end-to-end webhook test](https://github.com/rustfs/rustfs/blob/03c8a1733d57a6ffc3095f63f765d396f5d04a3a/crates/e2e_test/src/notification_webhook_test.rs)
  (target ARN format)
- [Testcontainers: exposing host ports to containers](https://java.testcontainers.org/features/networking/#exposing-host-ports-to-the-container)
