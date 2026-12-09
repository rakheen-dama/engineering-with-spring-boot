-- Episode 9: offers sent to drivers' phones, and the outcome of each ride request.
CREATE TABLE offers (
    ride_id    TEXT        NOT NULL,
    driver_id  TEXT        NOT NULL,
    city       TEXT        NOT NULL,
    offered_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (ride_id, driver_id)
);
CREATE TABLE rides (
    ride_id   TEXT PRIMARY KEY,
    status    TEXT        NOT NULL,   -- ASSIGNED or NO_DRIVER
    driver_id TEXT,
    closed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
