-- Episode 3's `table` ❌: a row per driver, updated by every ping. A B-tree narrows down one of the two directions.
CREATE TABLE positions (
    driver_id text PRIMARY KEY,
    lat       double precision NOT NULL,
    lng       double precision NOT NULL,
    session   text             NOT NULL,
    seq       bigint           NOT NULL,
    seen_at   timestamptz      NOT NULL,
    busy      boolean          NOT NULL DEFAULT false,
    version   bigint           NOT NULL DEFAULT 0
);
CREATE INDEX positions_by_lat ON positions (lat);
