-- Frontrow's one database. The rules that must hold whatever the code does are constraints here: one ticket per seat,
-- a ledger that can't go below zero, and only known states.

CREATE TABLE events (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name          text        NOT NULL,
    seat_rows     int         NOT NULL CHECK (seat_rows BETWEEN 0 AND 50),
    seats_per_row int         NOT NULL CHECK (seats_per_row BETWEEN 0 AND 60),
    created_at    timestamptz NOT NULL DEFAULT now()
);

-- An order is one checkout: the seats and standing tickets held together, with one deadline. A hold is data, not a
-- database lock: it counts while expires_at lies ahead and stops counting the moment it passes, whether or not the
-- sweeper has marked it 'expired' yet. seat_labels keeps what was asked for, after the seats have moved on.
CREATE TABLE orders (
    id                uuid        PRIMARY KEY DEFAULT uuidv7(),
    event_id          bigint      NOT NULL REFERENCES events (id),
    buyer             text        NOT NULL,
    status            text        NOT NULL CHECK (status IN ('held', 'paid', 'released', 'expired')),
    expires_at        timestamptz NOT NULL,
    seat_labels       text[]      NOT NULL,
    standing_quantity int         NOT NULL CHECK (standing_quantity BETWEEN 0 AND 4),
    created_at        timestamptz NOT NULL DEFAULT now(),
    finished_at       timestamptz,                             -- paid, released or marked expired
    CHECK (cardinality(seat_labels) + standing_quantity BETWEEN 1 AND 4)
);
CREATE INDEX orders_by_buyer ON orders (buyer, created_at DESC);
CREATE INDEX orders_by_event_buyer ON orders (event_id, buyer);          -- the per-customer limit counts these
CREATE INDEX orders_live_holds ON orders (event_id, expires_at) WHERE status = 'held';
CREATE INDEX orders_to_delete ON orders (finished_at) WHERE status IN ('released', 'expired');

-- The seat row is the source of truth for that seat: sold, or held while reserved_until lies ahead, or free.
CREATE TABLE seats (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id       bigint NOT NULL REFERENCES events (id),
    row_index      int    NOT NULL,                            -- 1 = the front row; the order seats are locked in
    row_label      text   NOT NULL,
    seat_number    int    NOT NULL,
    status         text   NOT NULL DEFAULT 'available' CHECK (status IN ('available', 'sold')),
    order_id       uuid   REFERENCES orders (id),
    reserved_until timestamptz,
    UNIQUE (event_id, row_index, seat_number),
    UNIQUE (event_id, row_label, seat_number),
    CHECK (reserved_until IS NULL OR order_id IS NOT NULL),    -- a hold belongs to an order
    CHECK (status = 'available' OR order_id IS NOT NULL)       -- and so does a sale
);
CREATE INDEX seats_by_order ON seats (order_id) WHERE order_id IS NOT NULL;

-- The standing tier's ledger: what was on sale, and how many are not sold yet. Written once per paid order.
CREATE TABLE standing_tiers (
    id       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id bigint NOT NULL UNIQUE REFERENCES events (id),
    stock    int    NOT NULL CHECK (stock BETWEEN 1 AND 100000),
    on_hand  int    NOT NULL CHECK (on_hand >= 0),
    CHECK (on_hand <= stock)
);

-- The pool: one row per standing ticket that can be taken right now, at most a capped number per tier. Buyers take
-- different rows instead of queueing on one counter. The primary key starts with the tier: "N free rows of this tier".
CREATE TABLE reservation_units (
    tier_id bigint NOT NULL REFERENCES standing_tiers (id),
    id      bigint GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (tier_id, id)
);

CREATE TABLE tickets (
    id        uuid        PRIMARY KEY DEFAULT uuidv7(),
    order_id  uuid        NOT NULL REFERENCES orders (id),
    event_id  bigint      NOT NULL REFERENCES events (id),
    seat_id   bigint      REFERENCES seats (id),               -- null: a standing ticket
    issued_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX one_ticket_per_seat ON tickets (seat_id) WHERE seat_id IS NOT NULL;
CREATE INDEX tickets_by_order ON tickets (order_id);
CREATE INDEX tickets_by_event ON tickets (event_id);

-- "Four per customer" is a rule across rows, which no row lock sees by itself. This row gives two requests from the
-- same customer something to collide on: whoever holds its lock is the only one counting and adding.
CREATE TABLE customer_limits (
    event_id bigint NOT NULL REFERENCES events (id),
    buyer    text   NOT NULL,
    PRIMARY KEY (event_id, buyer)
);
