package com.engineeringwithspringboot.flink.dedup;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import org.apache.flink.api.common.functions.OpenContext;
import org.apache.flink.api.common.state.ValueState;
import org.apache.flink.api.common.state.ValueStateDescriptor;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 6: remembers every click id it has ever seen. Correct, and a slow leak: one entry per
 * click, forever. State, checkpoints and restore time grow until the job falls over.
 */
@Component("dedup-forever")
class DedupForever implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        DedupedCount.define(env, ctx, new RememberForever());
    }

    static class RememberForever extends KeyedProcessFunction<String, Click, Click> {

        private transient ValueState<Boolean> seen;

        @Override
        public void open(OpenContext openContext) {
            seen = getRuntimeContext().getState(new ValueStateDescriptor<>("seen", Boolean.class));
        }

        @Override
        public void processElement(Click click, Context ctx, Collector<Click> out) throws Exception {
            if (seen.value() != null) return;
            seen.update(true);
            out.collect(click);
        }
    }
}
