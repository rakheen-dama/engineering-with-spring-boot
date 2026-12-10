-- Episode 3 counts statements per GraphQL request (the library is preloaded by compose and Testcontainers).
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;

CREATE TABLE venues (
    id      bigserial PRIMARY KEY,
    name    text NOT NULL,
    city    text NOT NULL,
    address text NOT NULL,
    manager text                      -- Keycloak username of the venue's manager (episode 8)
);

CREATE TABLE events (
    id          bigserial PRIMARY KEY,
    venue_id    bigint      NOT NULL REFERENCES venues,
    name        text        NOT NULL,
    description text        NOT NULL DEFAULT '',
    starts_at   timestamptz NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT clock_timestamp()
);
-- Episode 1: newest first, with id as the tie-breaker, overall and per venue.
CREATE INDEX events_newest       ON events (created_at DESC, id DESC);
CREATE INDEX events_venue_newest ON events (venue_id, created_at DESC, id DESC);

CREATE TABLE bookings (
    id         bigserial PRIMARY KEY,
    event_id   bigint        NOT NULL REFERENCES events,
    user_name  text          NOT NULL,
    section    text          NOT NULL,
    quantity   int           NOT NULL,
    total      numeric(10,2) NOT NULL,
    status     text          NOT NULL DEFAULT 'CONFIRMED',
    created_at timestamptz   NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX bookings_user ON bookings (user_name, id DESC);

CREATE TABLE tickets (
    id         bigserial PRIMARY KEY,
    event_id   bigint        NOT NULL REFERENCES events,
    section    text          NOT NULL,
    seat       text          NOT NULL,
    price      numeric(10,2) NOT NULL,
    booking_id bigint REFERENCES bookings
);
CREATE INDEX tickets_event_section ON tickets (event_id, section, id);

-- Episode 5: one row per (caller, Idempotency-Key): what was asked, and the reply that was given.
CREATE TABLE idempotency_keys (
    user_name    text        NOT NULL,
    key          text        NOT NULL,
    request_hash text        NOT NULL,
    status       int         NOT NULL,
    body         text        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_name, key)
);

-- Episode 8: API keys for programs, not people. Only the SHA-256 of a key is stored.
CREATE TABLE api_keys (
    id       bigserial PRIMARY KEY,
    name     text NOT NULL UNIQUE,
    key_hash text NOT NULL UNIQUE,
    role     text NOT NULL
);

-- Episode 10: server-side sessions shared by every app instance.
CREATE TABLE api_sessions (
    id         text PRIMARY KEY,
    user_name  text        NOT NULL,
    roles      text        NOT NULL,
    expires_at timestamptz NOT NULL
);
