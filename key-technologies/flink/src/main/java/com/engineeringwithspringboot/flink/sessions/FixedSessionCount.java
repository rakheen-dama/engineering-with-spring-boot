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
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 5b: "a visit" approximated as the half hour it falls in. A visit from 10:25 to 10:35 is
 * cut in two at 10:30, and a second visit at 10:50 lands in the same window as the second half of the
 * first. Fixed windows know the clock, not the user's activity.
 */
@Component("fixed-sessions")
class FixedSessionCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        Clicks.from(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)))
                .keyBy(Click::userId)
                .window(TumblingEventTimeWindows.of(Duration.ofMinutes(30)))
                .aggregate(new CountClicks(), new EmitWindowCount())
                .name("count per session").uid("count-per-session")
                .sinkTo(WindowCounts.upsert(ctx)).name("postgres").uid("postgres");
    }
}
