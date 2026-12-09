package com.engineeringwithspringboot.flink.pipeline;

import com.engineeringwithspringboot.flink.clicks.Click;
import java.time.Duration;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;

/** Episode 1's counting (event time, 10 s bound, tumbling windows), for episodes about something else. */
public final class ClickCounts {

    private ClickCounts() {
    }

    public static DataStream<WindowCount> perUser(StreamExecutionEnvironment env, JobContext ctx) {
        return Clicks.from(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)))
                .keyBy(Click::userId)
                .window(TumblingEventTimeWindows.of(ctx.window()))
                .aggregate(new CountClicks(), new EmitWindowCount())
                .name("count per user").uid("count-per-user");
    }
}
