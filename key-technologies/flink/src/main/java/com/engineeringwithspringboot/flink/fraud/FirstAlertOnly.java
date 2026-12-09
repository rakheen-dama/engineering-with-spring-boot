package com.engineeringwithspringboot.flink.fraud;

import java.time.Duration;
import org.apache.flink.api.common.functions.OpenContext;
import org.apache.flink.api.common.state.ValueState;
import org.apache.flink.api.common.state.ValueStateDescriptor;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

/**
 * Passes the first alert per id and forgets the id an hour (event time) later: episode 6's expiring
 * dedup. With velocity ids per account, that is one velocity alert per account per hour.
 */
class FirstAlertOnly extends KeyedProcessFunction<String, Alert, Alert> {

    private transient ValueState<Boolean> seen;

    @Override
    public void open(OpenContext openContext) {
        seen = getRuntimeContext().getState(new ValueStateDescriptor<>("seen", Boolean.class));
    }

    @Override
    public void processElement(Alert alert, Context ctx, Collector<Alert> out) throws Exception {
        if (seen.value() != null) return;
        seen.update(true);
        ctx.timerService().registerEventTimeTimer(alert.eventTime() + Duration.ofHours(1).toMillis());
        out.collect(alert);
    }

    @Override
    public void onTimer(long timestamp, OnTimerContext ctx, Collector<Alert> out) {
        seen.clear();
    }
}
