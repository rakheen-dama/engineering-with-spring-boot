package com.engineeringwithspringboot.flink.watermarks;

import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.Clicks;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import java.time.Duration;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.springframework.stereotype.Component;

/**
 * ✅/❌ Episode 4: watermark = newest timestamp minus 10 seconds. Clicks up to 10 s out of order are
 * counted. Two limits: a straggler later than the bound is still dropped, and a partition that
 * receives nothing holds the watermark (the minimum over all partitions) back forever.
 */
@Component("bounded")
class BoundedCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        WindowedCount.define(env, ctx, Clicks.boundedOutOfOrder(Duration.ofSeconds(10)));
    }
}
