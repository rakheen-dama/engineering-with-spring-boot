-- What the pages read, and the steps of a cash-out look for. No new table, so nothing to grant.

-- Every step of one top-up or cash-out: its page, and cash_out_step_follows, which looks for the step before.
CREATE INDEX movements_reference ON movements (reference) WHERE reference IS NOT NULL;

-- What somebody has on hold: their holds without those that have ended. A shop has thousands of movements and few of these.
CREATE INDEX movements_on_hold ON movements (owner_account) INCLUDE (kind, amount)
    WHERE kind IN ('cash_out_hold', 'cash_out_paid', 'cash_out_given_back');
