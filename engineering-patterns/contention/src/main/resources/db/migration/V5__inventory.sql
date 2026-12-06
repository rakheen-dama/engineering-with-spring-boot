-- Episode 9 (capstone): interchangeable inventory with a bounded pool of unit rows.

-- The ledger: how many units the merchant really has.
create table inventory_items
(
    id      bigint generated always as identity primary key,
    name    text not null,
    on_hand int  not null check (on_hand >= 0)
);

-- The pool: one row per currently reservable unit, capped and refilled.
-- Primary key leads with item_id so "give me N free units of item X" is an index range scan.
create table reservation_units
(
    item_id bigint not null references inventory_items (id),
    id      bigint generated always as identity,
    primary key (item_id, id)
);

-- Holds: a reservation with a deadline. Expiry is just a WHERE clause.
create table holds
(
    id         bigint generated always as identity primary key,
    item_id    bigint      not null references inventory_items (id),
    user_id    text        not null,
    quantity   int         not null check (quantity > 0),
    status     text        not null default 'active' check (status in ('active', 'claimed', 'released')),
    expires_at timestamptz not null,
    created_at timestamptz not null default now()
);

create index holds_active_idx on holds (item_id, expires_at) where status = 'active';
