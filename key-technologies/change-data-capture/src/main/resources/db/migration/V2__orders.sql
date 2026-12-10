-- Episode 6: shipping emails.
CREATE TABLE orders (
    id             bigserial PRIMARY KEY,
    customer_email text NOT NULL,
    status         text NOT NULL            -- PROCESSING, SHIPPED; rows imported from the old system say 'shipped'
);
-- The row-based consumers compare the old and new status, so updates must log the old row.
ALTER TABLE orders REPLICA IDENTITY FULL;

-- The transactional outbox: written in the same transaction as the business change it describes.
CREATE TABLE outbox_events (
    event_id     uuid PRIMARY KEY,
    event_type   text        NOT NULL,
    aggregate_id bigint      NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now()
);

-- Stand-in for the mail provider: one row per email handed over, per strategy.
CREATE TABLE email_queue (
    id       bigserial PRIMARY KEY,
    strategy text        NOT NULL,
    order_id bigint      NOT NULL,
    queued_at timestamptz NOT NULL DEFAULT now()
);

-- What each consumer has already handled: a log position (row-dedup) or a business event id (outbox).
CREATE TABLE handled_positions (
    consumer text   NOT NULL,
    lsn      bigint NOT NULL,
    PRIMARY KEY (consumer, lsn)
);
CREATE TABLE handled_events (
    consumer text NOT NULL,
    event_id uuid NOT NULL,
    PRIMARY KEY (consumer, event_id)
);
