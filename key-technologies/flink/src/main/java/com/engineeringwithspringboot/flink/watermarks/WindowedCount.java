package com.engineeringwithspringboot.flink.watermarks;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.CountClicks;
import com.engineeringwithspringboot.flink.pipeline.EmitWindowCount;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.WindowCounts;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;

/** Episode 4's jobs share the counting; only the watermark strategy changes. */
final class WindowedCount {

    private WindowedCount() {
    }

    static void define(StreamExecutionEnvironment env, JobContext ctx, WatermarkStrategy<Click> watermarks) {
        Clicks.from(env, ctx, watermarks)
                .keyBy(Click::userId)
                .window(TumblingEventTimeWindows.of(ctx.window()))
                .aggregate(new CountClicks(), new EmitWindowCount())
                .name("count per user").uid("count-per-user")
                .sinkTo(WindowCounts.upsert(ctx)).name("postgres").uid("postgres");
    }
}
