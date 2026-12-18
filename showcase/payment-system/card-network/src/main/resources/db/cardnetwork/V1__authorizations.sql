-- What the card network knows, by the reference the acquirer (Copperbell) sent. It survives a restart: a network that
-- forgot the day's approvals would make the settlement run report every one of them as missing.

CREATE TABLE authorizations (
    reference           text PRIMARY KEY,
    order_id            text,                            -- null in a reversal whose authorization never arrived,
    merchant            text,                            -- like merchant, last4, amount and currency
    last4               text CHECK (length(last4) = 4),  -- of the card number, all that is kept of it
    amount              bigint,
    currency            text,
    status              text NOT NULL CHECK (status IN ('approved', 'declined', 'reversed')),
    auth_code           text,
    decline_code        text,
    at                  timestamptz NOT NULL,
    settlement_included boolean NOT NULL DEFAULT true,   -- the demo's: left out of the settlement file,
    settlement_amount   bigint                           -- or in it with another amount
);
CREATE INDEX authorizations_order ON authorizations (order_id, at);
CREATE INDEX authorizations_at ON authorizations (at);
