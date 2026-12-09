package com.engineeringwithspringboot.flink.state;

import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.PostgresSink;

/** Sink for running totals: the row always holds the latest total the job emitted. */
final class RunningCounts {

    private RunningCounts() {
    }

    static PostgresSink<RunningCount> latest(JobContext ctx) {
        var runId = ctx.runId();
        return new PostgresSink<>(ctx.database(), """
                insert into running_counts (run_id, key, clicks) values (?, ?, ?)
                on conflict (run_id, key) do update set clicks = excluded.clicks""",
                (st, count) -> {
                    st.setString(1, runId);
                    st.setString(2, count.key());
                    st.setLong(3, count.clicks());
                });
    }
}
