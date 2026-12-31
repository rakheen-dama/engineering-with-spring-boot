-- What checks/shards.ts puts into a shard, on loan-counter's own tables.
INSERT INTO shard_identity (id, shard, shards, partitions, time_zone) VALUES (1, 0, 4, 4, 'Europe/London');
UPDATE window_position SET minute = '2026-07-01T13:07:00Z';
-- qa-x-a: 4 loans in July (one just after midnight in London, so still June in UTC), 2 of them in the last 60 minutes, one 60 minutes ago. hw-0001: 170 from before.
INSERT INTO loans_by_minute (title_id, minute, loans) VALUES ('qa-x-a', '2026-07-01T13:07:00Z', 1), ('qa-x-a', '2026-07-01T12:08:00Z', 1), ('qa-x-a', '2026-07-01T12:07:00Z', 1);
INSERT INTO loans_last_hour (title_id, loans) VALUES ('qa-x-a', 2);
INSERT INTO loans_by_hour (title_id, hour, loans) VALUES ('qa-x-a', '2026-07-01T13:00:00Z', 1), ('qa-x-a', '2026-07-01T12:00:00Z', 2), ('qa-x-a', '2026-06-30T23:00:00Z', 1), ('hw-0001', '2026-07-01T12:00:00Z', 5);
INSERT INTO loans_by_day (title_id, day, loans) VALUES ('qa-x-a', '2026-06-30T23:00:00Z', 4), ('hw-0001', '2026-06-30T23:00:00Z', 5);
INSERT INTO loans_by_month (title_id, month, loans) VALUES ('qa-x-a', '2026-06-30T23:00:00Z', 4), ('hw-0001', '2026-06-30T23:00:00Z', 5);
INSERT INTO loans_ever (title_id, loans) VALUES ('qa-x-a', 4), ('hw-0001', 175);
INSERT INTO window_totals (kind, start, loans, came_in_later) VALUES ('hour', '2026-07-01T13:00:00Z', 1, 0), ('hour', '2026-07-01T12:00:00Z', 7, 0), ('hour', '2026-06-30T23:00:00Z', 1, 0), ('day', '2026-06-30T23:00:00Z', 9, 0), ('month', '2026-06-30T23:00:00Z', 9, 0), ('ever', '1970-01-01T00:00:00Z', 179, 0);
