package com.engineeringwithspringboot.flink.watermarks;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 4: assumes clicks arrive in timestamp order, so the watermark follows the newest click
 * seen. One click from 10:05:02 closes the 10:00 window; the 10:04:58 click that arrives a moment
 * later is late, and the window operator drops it (Flink counts it in numLateRecordsDropped).
 */
@Component("monotonous")
class MonotonousCount implements ClickJob {

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        WindowedCount.define(env, ctx, WatermarkStrategy.<Click>forMonotonousTimestamps()
                .withTimestampAssigner((click, kafkaTimestamp) -> click.eventTime()));
    }
}
