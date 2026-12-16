-- One notification per wallet transaction and user account it touched (a stand-in for a push or an email).
-- The primary key makes a redelivered event (Kafka delivers at least once) a no-op.
CREATE TABLE notifications (
    transaction_id uuid        NOT NULL,
    account_id     text        NOT NULL,
    kind           text        NOT NULL,
    direction      text        NOT NULL CHECK (direction IN ('IN', 'OUT')),
    amount         bigint      NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (transaction_id, account_id)
);
CREATE INDEX notifications_account ON notifications (account_id, created_at);
