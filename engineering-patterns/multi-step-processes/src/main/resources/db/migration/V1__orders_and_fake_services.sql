-- ── Our order and where it has got to ─────────────────────────────────
create table orders (
    id             bigserial primary key,
    strategy       text        not null,
    sku            text        not null,
    quantity       int         not null check (quantity > 0),
    amount_cents   bigint      not null check (amount_cents > 0),
    pick_required  boolean     not null default false,
    -- IN_PROGRESS, AWAITING_PICK, COMPENSATING, COMPLETED, COMPENSATED, FAILED, NEEDS_ATTENTION
    status         text        not null,
    -- The next forward step to run: CHARGE, RESERVE, LABEL, PICK, EMAIL, DONE
    next_step      text        not null default 'CHARGE',
    -- The next step to undo while COMPENSATING (walks backwards to CHARGE)
    undo_step      text,
    -- Whoever drives this order owns it until lease_until. Null: nobody needs to.
    lease_until    timestamptz,
    -- Episode 5: when to give up waiting for the warehouse.
    wake_at        timestamptz,
    attempts       int         not null default 0,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);

create index orders_stalled on orders (strategy, status, lease_until);
create index orders_waiting on orders (status, wake_at) where status = 'AWAITING_PICK';

-- ── Fakes of other companies' systems ─────────────────────────────────
-- Each one commits on its own (it is not our database), so a crash in our code
-- can never roll it back. Where the real thing supports idempotency keys, so does the fake.

create table stock (
    sku        text primary key,
    available  int not null check (available >= 0)
);

create table gateway_charges (
    id               bigserial primary key,
    order_id         bigint not null,
    amount_cents     bigint not null,
    idempotency_key  text unique,
    created_at       timestamptz not null default now()
);
create index gateway_charges_order on gateway_charges (order_id);

create table gateway_refunds (
    id               bigserial primary key,
    order_id         bigint not null,
    amount_cents     bigint not null,
    idempotency_key  text unique,
    created_at       timestamptz not null default now()
);
create index gateway_refunds_order on gateway_refunds (order_id);

create table reservations (
    id               bigserial primary key,
    order_id         bigint not null,
    sku              text   not null,
    quantity         int    not null,
    idempotency_key  text unique,
    released_at      timestamptz,
    created_at       timestamptz not null default now()
);
create index reservations_order on reservations (order_id);

create table shipping_labels (
    id               bigserial primary key,
    order_id         bigint not null,
    idempotency_key  text unique,
    voided_at        timestamptz,
    created_at       timestamptz not null default now()
);
create index shipping_labels_order on shipping_labels (order_id);

-- The email provider has no idempotency keys, only a log you can query.
create table emails_sent (
    id        bigserial primary key,
    order_id  bigint not null,
    kind      text   not null,
    sent_at   timestamptz not null default now()
);
create index emails_sent_order on emails_sent (order_id);

-- ── Episode 3: our side of "send this email once" ─────────────────────
create table email_sends (
    order_id  bigint not null,
    kind      text   not null,
    status    text   not null,          -- IN_PROGRESS, COMPLETED
    primary key (order_id, kind)
);

-- ── Episode 6: choreography bookkeeping ───────────────────────────────
-- Which events each worker has already handled (consumers see duplicates).
create table processed_events (
    worker    text not null,
    event_id  uuid not null,
    primary key (worker, event_id)
);

-- Events written in the same transaction as the state change, published later.
create table outbox (
    id            bigserial primary key,
    event_id      uuid   not null unique,
    order_id      bigint not null,
    type          text   not null,
    created_at    timestamptz not null default now(),
    published_at  timestamptz
);
create index outbox_unpublished on outbox (id) where published_at is null;
