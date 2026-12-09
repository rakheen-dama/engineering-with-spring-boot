package com.engineeringwithspringboot.flink.state;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import java.time.Duration;
import org.apache.flink.api.common.functions.OpenContext;
import org.apache.flink.api.common.state.ValueState;
import org.apache.flink.api.common.state.ValueStateDescriptor;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 2: the same counter, but the total is a {@code ValueState} registered with Flink. It is
 * scoped to the current key, stored in the state backend (RocksDB), and written into every checkpoint
 * together with the Kafka offsets, so a restore puts the counts and the read position back in step.
 */
@Component("keyed-state")
class KeyedStateCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        Clicks.from(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)))
                .keyBy(Click::userId)
                .process(new CountInState()).name("running count").uid("running-count")
                .sinkTo(RunningCounts.latest(ctx)).name("postgres").uid("postgres");
    }

    static class CountInState extends KeyedProcessFunction<String, Click, RunningCount> {

        private transient ValueState<Long> count;

        @Override
        public void open(OpenContext openContext) {
            count = getRuntimeContext().getState(new ValueStateDescriptor<>("count", Long.class));
        }

        @Override
        public void processElement(Click click, Context ctx, Collector<RunningCount> out) throws Exception {
            long next = (count.value() == null ? 0 : count.value()) + 1;
            count.update(next);
            out.collect(new RunningCount(click.userId(), next));
        }
    }
}
