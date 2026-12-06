# Blob storage: handling large file uploads

> Status: 🧪 6 episodes written, build green. `knownBroken` fails in exactly one
> class (`DirectNaiveUploadStrategyTest`). No load tests yet, so nothing below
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
tries the simplest direct upload: generate a presigned URL and hand it to the
client. It creates no database record, so the server loses track of the upload
and `completeUpload` fails with `FileNotFoundException`.

Without a server-side record the system cannot tell uploaded files from
abandoned ones, serve download links, enforce quotas or access control, or clean
up storage.

## See it fail

```bash
# The naive direct upload: no record, so completeUpload fails.
./gradlew :engineering-patterns:blob-storage:knownBroken

# All the working strategies.
./gradlew :engineering-patterns:blob-storage:test
```

## Episode roadmap

| # | Episode | Strategy | What it proves | Status |
|---|---------|----------|----------------|--------|
| 1 | Proxy upload | `proxy` | Correct, but every byte crosses the server | ✅ |
| 2 | Direct naive | `direct-naive` | A presigned URL without a record: the server loses the file | ❌ known-broken |
| 3 | Direct with tracking | `direct` | PENDING record + presigned URL; the client calls back when done. The server checks the stored size against the declared size, and the URL only accepts the declared Content-Type | ✅ |
| 4 | Reconciliation | — | A scheduled sweep settles uploads whose client never called back, and aborts the parts of abandoned multipart uploads. Status changes are conditional `UPDATE … WHERE status = 'PENDING'`, so the sweep and a late client cannot overwrite each other | ✅ |
| 5 | Multipart upload | `multipart` | Large files are split into 5 MB parts, each with its own presigned URL, and reassembled in order | ✅ |
| 6 | Signed downloads | — | Presigned GET URLs, so downloads skip the server too | ✅ |

### Why the sweep waits an hour

A record is only judged once it is older than `reconciliation.stale-after`
(default 1 hour). That must be longer than the 15-minute lifetime of an upload
URL: once the URL has expired the client cannot send more bytes, so a record the
sweep fails really was abandoned. The app refuses to start if it is configured
otherwise.

## Contract tests

One abstract [`UploadContractTest`](src/test/java/com/engineeringwithspringboot/blobstorage/UploadContractTest.java)
holds the rules every strategy must meet. Each strategy gets a subclass.

| Rule | What it asserts |
|------|-----------------|
| Upload produces correct state | After upload + complete: status COMPLETED, size matches, the stored bytes match |
| Idempotent completion | A second `completeUpload` returns `AlreadyCompleted` |
| Concurrent uploads succeed | 50 concurrent uploads all complete |

Other tests:

| Test | What it asserts |
|------|-----------------|
| `ReconciliationRaceTest` | A file the client completes while the sweep is checking it stays COMPLETED (the sweep's write updates 0 rows) |
| `ReconciliationServiceTest` | Orphaned uploads are completed, never-uploaded ones failed, recent ones left alone, abandoned multipart parts aborted |
| `DirectUploadStrategyTest` | An upload larger than declared is rejected and deleted; a PUT with a different Content-Type is refused by storage |
| `MultipartUploadStrategyTest` | An 11 MB file goes up as 3 parts and comes back byte for byte |
| `DownloadTest` | Presigned GET URLs serve the uploaded bytes; no URL for a file that is not uploaded |

## Results

Load tests are not written yet. The numbers will come from k6 runs in this repo,
with the hardware noted.

| Strategy | Throughput (uploads/s) | p99 latency | Server bytes in/out | Notes |
|----------|------------------------|-------------|---------------------|-------|
| `proxy` | | | | |
| `direct` | | | | |
| `multipart` | | | | |

## API

| Method | Path | Description |
|--------|------|-------------|
| `POST` | `/files?strategy=proxy&userId=` | Proxy upload (multipart form field `file`) |
| `POST` | `/files/initiate?strategy=&userId=&fileName=&contentType=&sizeBytes=` | Start a direct or multipart upload. Direct uploads must PUT with the returned `contentType` |
| `PUT` | `/files/{id}/complete` | Confirm a direct upload. `200` completed, `202` not uploaded yet, `422` rejected (e.g. size mismatch) |
| `PUT` | `/files/{id}/multipart/complete` | Body `{"uploadId": "...", "parts": [{"partNumber": 1, "etag": "..."}]}`. Assembles the parts, then completes |
| `GET` | `/files/{id}` | File metadata |
| `GET` | `/files/{id}/download?ttlMinutes=` | Presigned download URL, valid 1–60 minutes. `409` if the file is not uploaded |

## Infrastructure

- **S3-compatible storage**: MinIO, via a Testcontainers `GenericContainer` in
  tests and the root `compose.yaml` for `bootRun`. ⚠️ The `minio/minio` image
  can no longer be pulled from Docker Hub or quay.io; tests only pass on machines
  that already have it cached. A replacement is pending.
- **PostgreSQL 18**: file metadata.

## Further reading

- [Hello Interview: Large Blobs](https://www.hellointerview.com/learn/system-design/patterns/large-blobs)
- [Amazon S3: uploading objects with presigned URLs](https://docs.aws.amazon.com/AmazonS3/latest/userguide/PresignedUrlUploadObject.html)
- [Amazon S3: multipart upload overview](https://docs.aws.amazon.com/AmazonS3/latest/userguide/mpuoverview.html)
- [Amazon S3: aborting incomplete multipart uploads](https://docs.aws.amazon.com/AmazonS3/latest/userguide/abort-mpu.html)
