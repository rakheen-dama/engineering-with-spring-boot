package com.engineeringwithspringboot.flink.sinks;

import com.engineeringwithspringboot.flink.pipeline.ClickCounts;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.WindowCount;
import org.apache.flink.connector.base.DeliveryGuarantee;
import org.apache.flink.connector.kafka.sink.KafkaRecordSerializationSchema;
import org.apache.flink.connector.kafka.sink.KafkaSink;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 7: two-phase commit. Each subtask writes into a Kafka transaction; the checkpoint barrier
 * pre-commits it, and only when the whole checkpoint completes does Flink commit. Results written after
 * the last checkpoint sit in a transaction that is aborted on restore, so {@code read_committed}
 * consumers see every window exactly once. The price: results appear only at checkpoints.
 */
@Component("kafka-2pc")
class KafkaTransactionalCount implements ClickJob {

    public static String outputTopic(JobContext ctx) {
        return ctx.topic() + "-counts";
    }

    @Override
    public void define(StreamExecutionEnvironment env, JobContext ctx) {
        var sink = KafkaSink.<WindowCount>builder()
                .setBootstrapServers(ctx.kafkaBootstrap())
                .setDeliveryGuarantee(DeliveryGuarantee.EXACTLY_ONCE)
                .setTransactionalIdPrefix(ctx.runId())
                // Must stay under the broker's transaction.max.timeout.ms (15 minutes by default).
                .setProperty("transaction.timeout.ms", "600000")
                .setRecordSerializer(KafkaRecordSerializationSchema.<WindowCount>builder()
                        .setTopic(outputTopic(ctx))
                        .setValueSerializationSchema(new WindowCountSchema())
                        .build())
                .build();
        ClickCounts.perUser(env, ctx).sinkTo(sink).name("kafka").uid("kafka");
    }
}
