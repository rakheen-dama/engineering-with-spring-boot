-- An attempt's facts say whether it was answered from an idempotency key: the key is looked up by what it created.
CREATE INDEX idempotency_keys_resource ON idempotency_keys (resource_id);

-- One row per change stream, written when Kafka Connect first has a position of it saved. Until then payment-service
-- isn't ready: a connector that dies without a saved position snapshots again, and the changes made in between reach
-- the history only as their result. From then on payments don't wait for the change stream.
CREATE TABLE change_stream_starts (
    slot              text PRIMARY KEY,
    position_saved_at timestamptz NOT NULL
);
