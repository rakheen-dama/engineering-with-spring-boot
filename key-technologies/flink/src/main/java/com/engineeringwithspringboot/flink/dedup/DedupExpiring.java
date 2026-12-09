package com.engineeringwithspringboot.flink.dedup;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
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
 * ✅ Episode 6: a retry arrives within minutes, so a click id only needs remembering for a while.
 * Each id registers an event-time timer 10 minutes after the click; when the watermark passes it,
 * Flink calls onTimer and the entry is cleared. State is bounded by traffic in the horizon, and,
 * being event time, a replayed backlog expires exactly as it would have live.
 */
@Component("dedup-expiring")
class DedupExpiring implements ClickJob {

    static final Duration HORIZON = Duration.ofMinutes(10);

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        DedupedCount.define(env, ctx, new RememberForAWhile());
    }

    static class RememberForAWhile extends KeyedProcessFunction<String, Click, Click> {

        private transient ValueState<Boolean> seen;

        @Override
        public void open(OpenContext openContext) {
            seen = getRuntimeContext().getState(new ValueStateDescriptor<>("seen", Boolean.class));
        }

        @Override
        public void processElement(Click click, Context ctx, Collector<Click> out) throws Exception {
            if (seen.value() != null) return;
            seen.update(true);
            ctx.timerService().registerEventTimeTimer(click.eventTime() + HORIZON.toMillis());
            out.collect(click);
        }

        @Override
        public void onTimer(long timestamp, OnTimerContext ctx, Collector<Click> out) {
            seen.clear();
        }
    }
}
