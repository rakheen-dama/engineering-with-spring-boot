-- Episode 4: a flash-sale hold on one unit of stock, paid within the hold window or released.
CREATE TABLE holds (
    hold_id    TEXT PRIMARY KEY,
    status     TEXT        NOT NULL,          -- HELD, PAID, RELEASED
    paid       BOOLEAN     NOT NULL DEFAULT false, -- set by the payment callback (read by `hold-in-activity`)
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_at  TIMESTAMPTZ
);
