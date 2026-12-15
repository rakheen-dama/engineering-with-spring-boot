-- The customer's own data, built from webhooks.
CREATE TABLE orders_mirror (
    order_id   uuid PRIMARY KEY,
    account_id text NOT NULL,
    status     text NOT NULL,
    version    int  NOT NULL      -- the provider's version of the order: newer news only (episode 8)
);

-- Revenue booked on order.paid: an effect that must happen exactly once per payment (episode 7).
CREATE TABLE ledger (
    id           bigserial PRIMARY KEY,
    account_id   text        NOT NULL,
    order_id     uuid        NOT NULL,
    amount_cents bigint      NOT NULL,
    webhook_id   text,
    booked_at    timestamptz NOT NULL DEFAULT now()
);

-- webhook-ids already processed by each hook (episode 7), forgotten after the dedupe window. Per hook: every hook
-- stands for a separate customer application, and one event fanned out to several endpoints carries one id.
CREATE TABLE processed (
    hook         text        NOT NULL,
    webhook_id   text        NOT NULL,
    processed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (hook, webhook_id)
);
