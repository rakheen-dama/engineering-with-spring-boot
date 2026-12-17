-- A payment is booked once per account and event (webhook-id), whichever of the account's hooks gets it first.
-- Without it, an account with two endpoints receiving order.paid booked it twice (review of #63). Webhooks without
-- an id are not covered (NULLs are distinct): they can't be recognised, as before.
CREATE UNIQUE INDEX ledger_once_per_event ON ledger (account_id, webhook_id);
