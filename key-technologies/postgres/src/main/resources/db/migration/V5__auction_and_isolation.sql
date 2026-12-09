-- Episode 6: an auction accepts a bid only if it beats the current maximum.
CREATE TABLE auctions (
    id      bigint PRIMARY KEY,
    max_bid bigint NOT NULL,
    version bigint NOT NULL DEFAULT 0       -- only the occ-version strategy uses it
);

CREATE TABLE bids (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    auction_id bigint NOT NULL REFERENCES auctions (id),
    user_id   bigint NOT NULL,
    amount    bigint NOT NULL,
    outbid    bigint NOT NULL,              -- the maximum this bid was checked against and beat
    placed_at timestamptz NOT NULL DEFAULT now()
);

-- Episode 6b: tiny tables for the anomalies each isolation level lets through.
CREATE TABLE accounts (
    id      bigint PRIMARY KEY,
    balance bigint NOT NULL
);

CREATE TABLE on_call (
    doctor  text    PRIMARY KEY,
    on_call boolean NOT NULL
);
