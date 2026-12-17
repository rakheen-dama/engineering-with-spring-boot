-- The demo merchant's own data. It lives on the platform's Postgres server only to keep the laptop's memory budget
-- small; its database and user are as closed to the platform's services as theirs are to it.

-- Each hook's settings: the secrets it verifies with (newest first) and how it misbehaves on purpose.
CREATE TABLE hooks (
    name             text PRIMARY KEY,
    secrets          jsonb       NOT NULL DEFAULT '[]',
    rules            jsonb       NOT NULL DEFAULT '[]',   -- [{type, action, status, times (uses left), retryAfter}]
    refuse_challenge boolean     NOT NULL DEFAULT false,
    updated_at       timestamptz NOT NULL DEFAULT now()
);

-- Every request a hook received, and what it did with it.
CREATE TABLE received (
    id         bigserial PRIMARY KEY,
    hook       text        NOT NULL,
    at         timestamptz NOT NULL DEFAULT clock_timestamp(),
    type       text,
    webhook_id text,
    headers    jsonb       NOT NULL,
    body       text        NOT NULL,                    -- the first 4 KB
    status     int         NOT NULL,
    verdict    text        NOT NULL
);
CREATE INDEX received_by_hook ON received (hook, id);

-- The merchant's copy of its orders, newest version only.
CREATE TABLE orders_mirror (
    order_id   uuid PRIMARY KEY,
    account_id text        NOT NULL,
    status     text        NOT NULL,
    version    int         NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX orders_mirror_by_account ON orders_mirror (account_id, updated_at);

-- Revenue booked on order.paid: once per payment.
CREATE TABLE ledger (
    id           bigserial PRIMARY KEY,
    account_id   text        NOT NULL,
    order_id     uuid        NOT NULL,
    amount_cents bigint      NOT NULL,
    webhook_id   text,
    booked_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ledger_by_account ON ledger (account_id, id);

-- webhook-ids already processed by each hook, forgotten after the dedupe window. Per hook: every hook stands for a
-- separate application, and one event fanned out to several endpoints carries one id.
CREATE TABLE processed (
    hook         text        NOT NULL,
    webhook_id   text        NOT NULL,
    processed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (hook, webhook_id)
);
