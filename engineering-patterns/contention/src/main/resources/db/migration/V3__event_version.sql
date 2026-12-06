-- Episode 5: a value that changes on every write, for optimistic concurrency.
-- Deliberately NOT mapped with JPA @Version on Event: that would silently
-- protect the naive strategy too and spoil episode 1.
alter table events add column version bigint not null default 0;
