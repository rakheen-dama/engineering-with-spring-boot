package com.engineeringwithspringboot.flink.pipeline;

import java.sql.Timestamp;

/** The sink for window results: table {@code window_counts}, one row per run, key and window. */
public final class WindowCounts {

    /** Idempotent: writing the same window twice leaves the same row. */
    public static final String UPSERT = """
            insert into window_counts (run_id, key, window_start, window_end, clicks) values (?, ?, ?, ?, ?)
            on conflict (run_id, key, window_start) do update set clicks = excluded.clicks""";

    private WindowCounts() {
    }

    public static PostgresSink<WindowCount> upsert(JobContext ctx) {
        return sink(ctx, UPSERT);
    }

    public static PostgresSink<WindowCount> sink(JobContext ctx, String sql) {
        var runId = ctx.runId();
        return new PostgresSink<>(ctx.database(), sql, (st, count) -> {
            st.setString(1, runId);
            st.setString(2, count.key());
            st.setTimestamp(3, new Timestamp(count.windowStart()));
            st.setTimestamp(4, new Timestamp(count.windowEnd()));
            st.setLong(5, count.clicks());
        });
    }
}
