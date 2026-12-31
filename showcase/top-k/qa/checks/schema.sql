-- The tables of contracts/counting.md, "The shards", for checks/shards.ts only: the columns QA's own SQL reads or writes. The real ones are loan-counter's.
SET ROLE counter;
CREATE TABLE shard_identity (id int PRIMARY KEY, shard int);
CREATE TABLE window_position (id int PRIMARY KEY, minute timestamptz);
CREATE TABLE loans_by_minute (title_id text COLLATE "C", minute timestamptz, loans bigint, PRIMARY KEY (title_id, minute));
CREATE TABLE loans_last_hour (title_id text COLLATE "C" PRIMARY KEY, loans bigint);
CREATE TABLE loans_by_hour (title_id text COLLATE "C", hour timestamptz, loans bigint, PRIMARY KEY (title_id, hour));
CREATE TABLE loans_by_day (title_id text COLLATE "C", day timestamptz, loans bigint, PRIMARY KEY (title_id, day));
CREATE TABLE loans_by_month (title_id text COLLATE "C", month timestamptz, loans bigint, PRIMARY KEY (title_id, month));
CREATE TABLE loans_ever (title_id text COLLATE "C" PRIMARY KEY, loans bigint);
CREATE TABLE window_totals (kind text, start timestamptz, loans bigint, came_in_later bigint, PRIMARY KEY (kind, start));
CREATE TABLE set_aside (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, partition int, first_offset bigint, last_offset bigint, request_key text, copy text, loans int, reason text, loaned_from timestamptz, loaned_to timestamptz, set_aside_at timestamptz);
CREATE TABLE gaps (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, partition int, reason text, from_offset bigint, to_offset bigint, loaned_from timestamptz, loaned_to timestamptz, noticed_at timestamptz);
SELECT create_hypertable('loans_by_minute', by_range('minute', INTERVAL '1 hour'));
SELECT create_hypertable('loans_by_hour', by_range('hour', INTERVAL '7 days'));
INSERT INTO shard_identity VALUES (1, 0);
INSERT INTO window_position VALUES (1, '2026-07-01T13:07:00Z');
-- qa-x-a: 3 loans in July (one just after midnight in London, so still June in UTC), 2 of them in the last 60 minutes, one 60 minutes ago. hw-0001: 170 from before.
INSERT INTO loans_by_minute VALUES ('qa-x-a', '2026-07-01T13:07:00Z', 1), ('qa-x-a', '2026-07-01T12:08:00Z', 1), ('qa-x-a', '2026-07-01T12:07:00Z', 1);
INSERT INTO loans_last_hour VALUES ('qa-x-a', 2);
INSERT INTO loans_by_hour VALUES ('qa-x-a', '2026-07-01T13:00:00Z', 1), ('qa-x-a', '2026-07-01T12:00:00Z', 2), ('qa-x-a', '2026-06-30T23:00:00Z', 1), ('hw-0001', '2026-07-01T12:00:00Z', 5);
INSERT INTO loans_by_day VALUES ('qa-x-a', '2026-06-30T23:00:00Z', 4), ('hw-0001', '2026-06-30T23:00:00Z', 5);
INSERT INTO loans_by_month VALUES ('qa-x-a', '2026-06-30T23:00:00Z', 4), ('hw-0001', '2026-06-30T23:00:00Z', 5);
INSERT INTO loans_ever VALUES ('qa-x-a', 4), ('hw-0001', 175);
INSERT INTO window_totals VALUES ('hour', '2026-07-01T13:00:00Z', 1, 0), ('hour', '2026-07-01T12:00:00Z', 7, 0), ('hour', '2026-06-30T23:00:00Z', 1, 0), ('day', '2026-06-30T23:00:00Z', 9, 0), ('month', '2026-06-30T23:00:00Z', 9, 0), ('ever', '1970-01-01T00:00:00Z', 179, 0);
