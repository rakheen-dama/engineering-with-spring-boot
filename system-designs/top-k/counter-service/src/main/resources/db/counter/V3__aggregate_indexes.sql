-- Episode 8b: one index per continuous aggregate for its reads, not two. TimescaleDB gives each aggregate's
-- materialized hypertable its own index on the bucket alone ((day), (month)). It competes with ours,
-- (bucket, views DESC, video_id), whenever both match `day = ?`, and the planner chooses on its row estimate.
--
-- The day readers ask for is the newest one, the one the statistics are least likely to know: taken while the
-- aggregate held 19 days, every one of them in the list of most common values, they estimate any other day at 1 row.
-- For 1 row, the bucket index plus a sort looked cheaper: the day's top 10 read all 782 of its rows (3 test runs in
-- 10; NewestDayStatisticsTest builds that state every time). Our index also starts with the bucket, so it serves
-- every lookup the dropped one did, including the refresh's own deletes by bucket range.
DO $$
DECLARE
    bucket_index regclass;
BEGIN
    FOR bucket_index IN
        SELECT x.indexrelid::regclass
        FROM timescaledb_information.continuous_aggregates c
        JOIN pg_class h ON h.relname = c.materialization_hypertable_name
        JOIN pg_namespace hn ON hn.oid = h.relnamespace AND hn.nspname = c.materialization_hypertable_schema
        JOIN pg_index x ON x.indrelid = h.oid
        WHERE c.view_name IN ('cagg_views_by_day', 'cagg_views_by_month') AND x.indnatts = 1
    LOOP
        EXECUTE format('DROP INDEX %s', bucket_index);
    END LOOP;
END $$;
