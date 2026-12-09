package com.engineeringwithspringboot.flink.sinks;

import com.engineeringwithspringboot.flink.pipeline.ClickCounts;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.WindowCounts;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 7: the sink adds each window result to the row. Flink's state is exactly-once, but after a
 * restore it replays everything since the checkpoint, and windows that had already reached Postgres
 * fire again: their clicks are added twice.
 */
@Component("increment-sink")
class IncrementSinkCount implements ClickJob {

    static final String INCREMENT = """
            insert into window_counts (run_id, key, window_start, window_end, clicks) values (?, ?, ?, ?, ?)
            on conflict (run_id, key, window_start) do update set clicks = window_counts.clicks + excluded.clicks""";

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        ClickCounts.perUser(env, ctx)
                .sinkTo(WindowCounts.sink(ctx, INCREMENT)).name("postgres").uid("postgres");
    }
}
