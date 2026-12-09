package com.engineeringwithspringboot.flink.fraud;

import com.engineeringwithspringboot.flink.pipeline.JobContext;
import java.time.Duration;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 9: "3 large payments within 30 minutes" as 30-minute tumbling windows. Cheap, and blind
 * at the boundaries: payments at 10:28, 10:31 and 10:33 are 5 minutes apart, but split 1 + 2
 * across the 10:00 and 10:30 windows, so no window ever holds all three.
 */
@Component("velocity-tumbling")
class VelocityTumbling implements FraudJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        FraudDetection.define(env, ctx, TumblingEventTimeWindows.of(Duration.ofMinutes(30)));
    }
}
