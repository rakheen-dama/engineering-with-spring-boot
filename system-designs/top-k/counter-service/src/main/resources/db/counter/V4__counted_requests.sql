-- Episode 11: the requests this shard has counted, one row per request (not per view), and which attempt of it was
-- counted. A player resends a request with the same Idempotency-Key when it got no 202; the shard counts the first
-- copy it sees and skips the others. Rows older than counter.dedupe-window are deleted: a resend must come within it.
CREATE TABLE counted_requests (
    request_key text        PRIMARY KEY,
    copy_id     text        NOT NULL,
    counted_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX counted_requests_counted_at ON counted_requests (counted_at);
