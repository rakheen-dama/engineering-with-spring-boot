-- What a rider was told a trip would cost. The price is ours: a request names a fare, never an amount.
CREATE TABLE fares (
    id          uuid PRIMARY KEY,
    rider_id    text             NOT NULL,
    pickup_lat  double precision NOT NULL,
    pickup_lng  double precision NOT NULL,
    dest_lat    double precision NOT NULL,
    dest_lng    double precision NOT NULL,
    metres      integer          NOT NULL,
    seconds     integer          NOT NULL,
    cents       integer          NOT NULL CHECK (cents > 0),
    expires_at  timestamptz      NOT NULL
);

CREATE TABLE rides (
    id           uuid PRIMARY KEY,
    fare_id      uuid        NOT NULL REFERENCES fares,
    -- Episode 2: the fare again, but unique (fare-once). NULL with the ❌ option, and NULLs don't collide.
    request_key  uuid UNIQUE,
    rider_id     text        NOT NULL,
    status       text        NOT NULL
        CHECK (status IN ('MATCHING', 'MATCHED', 'PICKED_UP', 'COMPLETED', 'CANCELLED', 'NO_DRIVERS')),
    driver_id    text,
    requested_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    match_by     timestamptz NOT NULL,          -- matched by then, or NO_DRIVERS
    closed_at    timestamptz                    -- when the search ended: a match, a cancellation, no drivers
);

-- Every time a ride was put to a driver. Without an outcome and past expires_at, it simply ran out: nobody has to
-- come by and mark it.
CREATE TABLE offers (
    id          uuid PRIMARY KEY,
    ride_id     uuid        NOT NULL REFERENCES rides,
    driver_id   text        NOT NULL,
    offered_at  timestamptz NOT NULL,
    expires_at  timestamptz NOT NULL,
    answered_at timestamptz,
    outcome     text CHECK (outcome IN ('ACCEPTED', 'DECLINED', 'WITHDRAWN'))
);
CREATE INDEX offers_by_ride ON offers (ride_id);

-- What a driver is doing, one row each. offer_id is theirs until offer_until (episode 5: a lease; whoever comes after
-- that may simply take the row), ride_id until the ride is over.
CREATE TABLE drivers (
    driver_id   text PRIMARY KEY,
    offer_id    uuid,
    offer_until timestamptz,
    ride_id     uuid,
    version     bigint NOT NULL DEFAULT 0       -- goes up with every change of ride_id; events carry it
);

CREATE TABLE outbox (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    topic       text NOT NULL,
    key         text NOT NULL,
    payload     text NOT NULL,
    traceparent text
);
