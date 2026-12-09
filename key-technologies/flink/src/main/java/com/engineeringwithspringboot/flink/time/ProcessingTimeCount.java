package com.engineeringwithspringboot.flink.time;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.CountClicks;
import com.engineeringwithspringboot.flink.pipeline.EmitWindowCount;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.WindowCounts;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingProcessingTimeWindows;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 3: windows by processing time, the wall clock of the machine running the operator.
 * Fine for "what is arriving right now" (the lesson's live dashboard), wrong for "how many clicks
 * happened between 10:00 and 10:05": a backlog replayed after an outage lands in the window of the
 * moment it is read.
 */
@Component("processing-time")
class ProcessingTimeCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        Clicks.from(env, ctx, WatermarkStrategy.noWatermarks())
                .keyBy(Click::userId)
                .window(TumblingProcessingTimeWindows.of(ctx.window()))
                .aggregate(new CountClicks(), new EmitWindowCount())
                .name("count per user").uid("count-per-user")
                .sinkTo(WindowCounts.upsert(ctx)).name("postgres").uid("postgres");
    }
}
