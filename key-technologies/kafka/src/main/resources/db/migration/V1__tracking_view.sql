-- Episode 1: the tracking view, the latest known status of each parcel.
CREATE TABLE parcel_status (
    parcel_id  text        PRIMARY KEY,
    status     text        NOT NULL,
    seq        int         NOT NULL,   -- the scan's position in the parcel's journey (1 = picked up)
    updated_at timestamptz NOT NULL DEFAULT now()
);
