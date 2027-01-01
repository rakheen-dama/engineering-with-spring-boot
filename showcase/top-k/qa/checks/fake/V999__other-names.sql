-- For checks/shards.ts, by hand: a migration after which QA's own SQL no longer fits. The check must then fail.
ALTER TABLE loans_by_hour RENAME COLUMN loans TO lent;
