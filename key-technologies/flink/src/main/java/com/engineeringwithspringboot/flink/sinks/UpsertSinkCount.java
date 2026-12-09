package com.engineeringwithspringboot.flink.sinks;

import com.engineeringwithspringboot.flink.pipeline.ClickCounts;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.WindowCounts;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 7: the sink sets the row to the window's result, keyed by (run, user, window start). A
 * replayed window produces the same result and writes the same row: at-least-once delivery, exactly-once
 * effect. This is the sink every other episode uses.
 */
@Component("upsert-sink")
class UpsertSinkCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        ClickCounts.perUser(env, ctx)
                .sinkTo(WindowCounts.sink(ctx, WindowCounts.UPSERT)).name("postgres").uid("postgres");
    }
}
