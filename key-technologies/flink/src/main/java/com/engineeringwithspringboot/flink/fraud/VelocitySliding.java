package com.engineeringwithspringboot.flink.fraud;

import com.engineeringwithspringboot.flink.pipeline.JobContext;
import java.time.Duration;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.SlidingEventTimeWindows;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 9: 30-minute windows that start every 5 minutes, so any burst shorter than 25 minutes is
 * whole in at least one window. Each payment sits in 6 windows: more state and more firings, the
 * price of the accuracy, and several windows report the same burst (the dedup step handles that).
 */
@Component("velocity-sliding")
class VelocitySliding implements FraudJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        FraudDetection.define(env, ctx, SlidingEventTimeWindows.of(Duration.ofMinutes(30), Duration.ofMinutes(5)));
    }
}
