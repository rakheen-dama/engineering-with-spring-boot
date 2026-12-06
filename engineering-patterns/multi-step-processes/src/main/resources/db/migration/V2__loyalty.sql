-- ── Episode 9: a loyalty program fed by completed orders ──────────────
alter table orders add column customer_id text not null default 'guest';

-- What the loyalty workflow has told the outside world (tests and the API read this).
create table loyalty_accounts (
    customer_id  text primary key,
    points       bigint not null default 0,
    tier         text   not null default 'BRONZE',
    updated_at   timestamptz not null default now()
);

-- One row per order credited: what makes awarding points safe to retry.
create table loyalty_awards (
    customer_id  text   not null,
    order_id     bigint not null,
    points       bigint not null,
    awarded_at   timestamptz not null default now(),
    primary key (customer_id, order_id)
);
