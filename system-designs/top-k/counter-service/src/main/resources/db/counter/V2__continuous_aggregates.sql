-- Episode 8b: TimescaleDB keeps the day and month rollups from the hour rows: continuous aggregates, a day from its
-- hours and a month from its days (hierarchical). Materialized only: a read sees what the last refresh computed;
-- counter-service refreshes before it reads (ContinuousAggregates). Created WITH NO DATA, so they cost nothing
-- until refreshed, whichever option runs.
CREATE MATERIALIZED VIEW cagg_views_by_day WITH (timescaledb.continuous, timescaledb.materialized_only = true) AS
SELECT time_bucket('1 day', hour) AS day, video_id, sum(views)::bigint AS views
FROM views_by_hour
GROUP BY 1, 2
WITH NO DATA;
CREATE INDEX cagg_views_by_day_top ON cagg_views_by_day (day, views DESC, video_id);

CREATE MATERIALIZED VIEW cagg_views_by_month WITH (timescaledb.continuous, timescaledb.materialized_only = true) AS
SELECT time_bucket('1 month', day) AS month, video_id, sum(views)::bigint AS views
FROM cagg_views_by_day
GROUP BY 1, 2
WITH NO DATA;
CREATE INDEX cagg_views_by_month_top ON cagg_views_by_month (month, views DESC, video_id);
