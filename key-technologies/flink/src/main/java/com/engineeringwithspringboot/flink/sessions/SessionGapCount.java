package com.engineeringwithspringboot.flink.sessions;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.CountClicks;
import com.engineeringwithspringboot.flink.pipeline.EmitWindowCount;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.WindowCounts;
import java.time.Duration;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.EventTimeSessionWindows;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 5b: session windows. Each click opens a window [click, click + gap); windows of one user
 * that overlap are merged, so a session lasts as long as the user keeps clicking and ends a gap after
 * the last click. The window's size comes from the data, not the clock. The AggregateFunction's
 * {@code merge} is what lets two counted windows become one.
 */
@Component("session-gap")
class SessionGapCount implements ClickJob {

    static final Duration GAP = Duration.ofMinutes(10);

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        Clicks.from(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)))
                .keyBy(Click::userId)
                .window(EventTimeSessionWindows.withGap(GAP))
                .aggregate(new CountClicks(), new EmitWindowCount())
                .name("count per session").uid("count-per-session")
                .sinkTo(WindowCounts.upsert(ctx)).name("postgres").uid("postgres");
    }
}
