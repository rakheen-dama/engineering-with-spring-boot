package com.engineeringwithspringboot.flink.time;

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
 * ✅ Episode 3: windows by event time, the timestamp inside each click. Watermarks, derived from those
 * timestamps, decide when a window is complete, so replaying a day-old backlog produces the same
 * windows as processing it live.
 */
@Component("event-time")
class EventTimeCount implements ClickJob {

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
