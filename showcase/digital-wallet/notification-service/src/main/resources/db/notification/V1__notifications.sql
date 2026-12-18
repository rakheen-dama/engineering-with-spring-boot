-- What people were told. One row per movement of money, whoever reads the event how often: the primary key sees to it.
CREATE TABLE notifications (
    movement_id text        PRIMARY KEY,           -- mv_..., the wallet's
    seq         bigint      GENERATED ALWAYS AS IDENTITY,   -- the order they arrived in, for two at the same moment
    user_id     text        NOT NULL,              -- usr_...: whose it is. Nobody else sees it
    kind        text        NOT NULL CHECK (kind IN ('transfer', 'top_up', 'cash_out_hold', 'cash_out_paid',
                                                     'cash_out_given_back', 'cash_out_returned')),
    text        text        NOT NULL,
    occurred_at timestamptz NOT NULL,              -- when the money moved, as the wallet says
    stored_at   timestamptz NOT NULL DEFAULT now(),
    read_at     timestamptz
);
CREATE INDEX notifications_newest ON notifications (user_id, occurred_at DESC, seq DESC);
CREATE INDEX notifications_unread ON notifications (user_id) WHERE read_at IS NULL;
CREATE INDEX notifications_age ON notifications (stored_at);
