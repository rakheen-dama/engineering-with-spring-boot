-- Episode 3's `gist-batched` ❌: the same rows with an index that knows two directions. ll_to_earth is from
-- `earthdistance`, which comes with PostgreSQL (postgres/init.sql installs it); PostGIS's default index is GiST too.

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
CREATE INDEX positions_by_place ON positions USING gist (ll_to_earth(lat, lng));
