-- Episode 9: a continuous aggregate's own hypertable gets chunks ten times its source's, so mon_1m had 10-day
-- chunks. Retention drops whole chunks (episode 7), and with 10-day chunks "keep 14 days" kept up to 24.
-- One-day chunks make the per-minute tier's retention as fine as the raw tier's. New chunks only: the existing
-- ones keep their size until they are dropped.
SELECT set_chunk_time_interval('mon_1m', INTERVAL '1 day');
