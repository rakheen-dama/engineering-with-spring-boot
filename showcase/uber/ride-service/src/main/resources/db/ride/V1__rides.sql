-- The one clock: this database's, to the millisecond, as the API tells times. VOLATILE, so it is read when it is asked and not
-- when the transaction began: what is decided after waiting for a lock is decided by the time of then.
CREATE FUNCTION this_moment() RETURNS timestamptz LANGUAGE sql VOLATILE
    AS $$ SELECT date_trunc('milliseconds', clock_timestamp()) $$;

CREATE TABLE people (
    id    text PRIMARY KEY,
    name  text NOT NULL,
    car   text,
    plate text,
    CHECK ((car IS NULL) = (plate IS NULL))      -- with a car: a driver; without: a rider
);

-- What a rider was told a trip would cost. The price is ours: a request names a fare, never an amount.
CREATE TABLE fares (
    id         uuid PRIMARY KEY,
    rider_id   text             NOT NULL REFERENCES people,
    pickup_lat double precision NOT NULL,
    pickup_lng double precision NOT NULL,
    dest_lat   double precision NOT NULL,
    dest_lng   double precision NOT NULL,
    metres     integer          NOT NULL,
    seconds    integer          NOT NULL,
    cents      integer          NOT NULL CHECK (cents > 0),
    expires_at timestamptz      NOT NULL,
    bought     boolean          NOT NULL DEFAULT false    -- a ride: the others are deleted a day after they ran out
);
CREATE INDEX fares_unused ON fares (expires_at) WHERE NOT bought;

CREATE TABLE rides (
    id           uuid PRIMARY KEY,
    fare_id      uuid        NOT NULL UNIQUE REFERENCES fares,     -- a fare buys one ride
    rider_id     text        NOT NULL REFERENCES people,
    status       text        NOT NULL
        CHECK (status IN ('MATCHING', 'MATCHED', 'PICKED_UP', 'COMPLETED', 'CANCELLED', 'NO_DRIVERS')),
    driver_id    text REFERENCES people,                           -- stays when the ride is cancelled after the match
    cancelled_by text CHECK (cancelled_by IN ('RIDER', 'DRIVER')),
    requested_at timestamptz NOT NULL,
    match_by     timestamptz NOT NULL,                             -- matched by then, or NO_DRIVERS
    matched_at   timestamptz,
    picked_up_at timestamptz,
    ended_at     timestamptz
);
CREATE UNIQUE INDEX rides_one_active ON rides (rider_id) WHERE status IN ('MATCHING', 'MATCHED', 'PICKED_UP');
-- The driver's row in drivers sees to this already; this is the net below it.
CREATE UNIQUE INDEX rides_one_per_driver ON rides (driver_id) WHERE status IN ('MATCHED', 'PICKED_UP');
CREATE INDEX rides_searching ON rides (match_by) WHERE status = 'MATCHING';
CREATE INDEX rides_by_rider ON rides (rider_id, requested_at DESC, id DESC);
CREATE INDEX rides_by_driver ON rides (driver_id, requested_at DESC, id DESC) WHERE driver_id IS NOT NULL;
CREATE INDEX rides_latest ON rides (requested_at DESC, id DESC);

-- Every time a ride was put to a driver. Without an outcome and past expires_at it simply ran out: nobody has to come by and
-- mark it.
CREATE TABLE offers (
    id            uuid PRIMARY KEY,
    ride_id       uuid        NOT NULL REFERENCES rides,
    driver_id     text        NOT NULL REFERENCES people,
    offered_at    timestamptz NOT NULL,
    expires_at    timestamptz NOT NULL,
    answered_at   timestamptz,
    outcome       text CHECK (outcome IN ('ACCEPTED', 'DECLINED', 'WITHDRAWN')),
    not_pushed    boolean     NOT NULL DEFAULT false,              -- withdrawn because the push failed: nobody was asked
    region        text,                                            -- how the driver was found: only shown
    shard         integer,
    regions_asked integer,
    metres        integer
);
CREATE INDEX offers_by_ride ON offers (ride_id, offered_at);

-- What each driver is doing, a row for everybody with a car. offer_id is a lease: theirs until offer_until, and nobody has to end
-- it. An answer empties it, so one that is still here after its end is an offer that nobody answered.
CREATE TABLE drivers (
    driver_id   text PRIMARY KEY REFERENCES people,
    offer_id    uuid,
    offer_until timestamptz,
    ride_id     uuid,
    version     bigint NOT NULL DEFAULT 0,                         -- one more with every change of ride_id; events carry it
    CHECK ((offer_id IS NULL) = (offer_until IS NULL))
);

CREATE TABLE outbox (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    topic       text NOT NULL,
    key         text NOT NULL,
    payload     text NOT NULL,
    traceparent text
);
