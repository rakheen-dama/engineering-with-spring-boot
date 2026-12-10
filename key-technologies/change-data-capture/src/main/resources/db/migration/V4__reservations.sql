-- Episode 8: a reservation holds stock until it expires.
CREATE TABLE stock (
    sku       text PRIMARY KEY,
    available int  NOT NULL CHECK (available >= 0)
);
CREATE TABLE reservations (
    id          bigserial PRIMARY KEY,
    strategy    text        NOT NULL,
    sku         text        NOT NULL REFERENCES stock (sku),
    qty         int         NOT NULL CHECK (qty > 0),
    expires_at  timestamptz NOT NULL,
    released_at timestamptz                      -- set exactly once, by whoever releases the hold
);
-- durable-job: the work itself, written in the same transaction as the reservation.
CREATE TABLE expiry_jobs (
    reservation_id bigint PRIMARY KEY REFERENCES reservations (id),
    run_at         timestamptz NOT NULL,
    done_at        timestamptz
);
CREATE INDEX expiry_jobs_due ON expiry_jobs (run_at) WHERE done_at IS NULL;
