package com.engineeringwithspringboot.flink.basics;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.CountClicks;
import com.engineeringwithspringboot.flink.pipeline.EmitWindowCount;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.WindowCounts;
import java.time.Duration;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.springframework.stereotype.Component;

/**
 * Episode 1: clicks per user per 5 minutes. Source (Kafka) → keyBy(user) → tumbling event-time
 * window → sink (Postgres). keyBy is where the graph splits: every click of one user goes to the
 * same subtask, which owns that user's window state.
 */
@Component("tumbling")
class TumblingCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        Clicks.from(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)))
                .keyBy(Click::userId)
                .window(TumblingEventTimeWindows.of(ctx.window()))
                .aggregate(new CountClicks(), new EmitWindowCount())
                .name("count per user").uid("count-per-user")
                .sinkTo(WindowCounts.upsert(ctx)).name("postgres").uid("postgres");
    }
}
