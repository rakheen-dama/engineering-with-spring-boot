-- ── Episode 11: an outbox read from the WAL instead of polled ─────────
-- Column names follow Debezium's outbox event router defaults.
-- Rows are deleted in the same transaction that inserts them: the table stays empty,
-- but the INSERT is still in the write-ahead log, and that is what Debezium reads.
create table cdc_outbox (
    id             uuid primary key,          -- the event id (Debezium copies it into an "id" header)
    aggregatetype  text  not null,            -- what kind of thing changed: 'order'
    aggregateid    text  not null,            -- which one: the order id, used as the Kafka key
    type           text  not null,            -- copied into an "eventType" header
    payload        jsonb not null,            -- the OrderEvent; becomes the Kafka message value
    created_at     timestamptz not null default now()
);
