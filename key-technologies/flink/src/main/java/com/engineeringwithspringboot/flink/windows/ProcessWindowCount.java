package com.engineeringwithspringboot.flink.windows;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.WindowCount;
import com.engineeringwithspringboot.flink.pipeline.WindowCounts;
import java.time.Duration;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 5: a ProcessWindowFunction sees every element of the window at once, so Flink has to keep
 * every click in window state until the window fires. Correct counts, but state (and every checkpoint)
 * grows with traffic instead of with the number of users.
 */
@Component("process-window")
class ProcessWindowCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        Clicks.from(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)))
                .keyBy(Click::userId)
                .window(TumblingEventTimeWindows.of(ctx.window()))
                .process(new CountBufferedClicks())
                .name("count per user").uid("count-per-user")
                .sinkTo(WindowCounts.upsert(ctx)).name("postgres").uid("postgres");
    }

    static class CountBufferedClicks extends ProcessWindowFunction<Click, WindowCount, String, TimeWindow> {

        @Override
        public void process(String user, Context ctx, Iterable<Click> clicks, Collector<WindowCount> out) {
            long count = 0;
            for (Click ignored : clicks) count++;
            out.collect(new WindowCount(user, ctx.window().getStart(), ctx.window().getEnd(), count));
        }
    }
}
