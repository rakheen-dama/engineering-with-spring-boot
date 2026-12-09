package com.engineeringwithspringboot.flink.state;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 2: the counter from "just hold it in memory in the service". The totals sit in a
 * HashMap field. Flink never sees it, so no checkpoint contains it: after a crash the source rewinds
 * to the checkpoint, but the counts start again from zero.
 */
@Component("field-state")
class FieldStateCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        Clicks.from(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)))
                .keyBy(Click::userId)
                .process(new CountInField()).name("running count").uid("running-count")
                .sinkTo(RunningCounts.latest(ctx)).name("postgres").uid("postgres");
    }

    static class CountInField extends KeyedProcessFunction<String, Click, RunningCount> {

        private final Map<String, Long> counts = new HashMap<>();

        @Override
        public void processElement(Click click, Context ctx, Collector<RunningCount> out) {
            long count = counts.merge(click.userId(), 1L, Long::sum);
            out.collect(new RunningCount(click.userId(), count));
        }
    }
}
