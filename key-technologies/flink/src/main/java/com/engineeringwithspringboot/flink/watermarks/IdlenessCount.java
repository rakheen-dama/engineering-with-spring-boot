package com.engineeringwithspringboot.flink.watermarks;

import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import java.time.Duration;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 4: a partition with no clicks for 2 seconds (processing time) is marked idle and no
 * longer holds the watermark back. When it gets data again it rejoins.
 */
@Component("idleness")
class IdlenessCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        WindowedCount.define(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10))
                .withIdleness(Duration.ofSeconds(2)));
    }
}
