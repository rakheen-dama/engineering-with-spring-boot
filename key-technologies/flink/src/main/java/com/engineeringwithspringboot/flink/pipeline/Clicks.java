package com.engineeringwithspringboot.flink.pipeline;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.clicks.ClickSchema;
import java.time.Duration;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;

/** The source every click job starts from. */
public final class Clicks {

    private Clicks() {
    }

    /**
     * Reads the topic from the consumer group's committed offsets (the earliest ones on a first run).
     * Flink keeps its real position in checkpoints; it commits to Kafka only for monitoring and for a
     * fresh job that starts without state.
     */
    public static DataStream<Click> from(StreamExecutionEnvironment env, JobContext ctx,
                                         WatermarkStrategy<Click> watermarks) {
        @SuppressWarnings("deprecation")   // the connector's API still takes Kafka's OffsetResetStrategy
        var startAt = OffsetsInitializer.committedOffsets(OffsetResetStrategy.EARLIEST);
        var source = KafkaSource.<Click>builder()
                .setBootstrapServers(ctx.kafkaBootstrap())
                .setTopics(ctx.topic())
                .setGroupId(ctx.groupId())
                .setStartingOffsets(startAt)
                .setValueOnlyDeserializer(new ClickSchema())
                .build();
        return env.fromSource(source, watermarks, "clicks").uid("clicks");
    }

    /** Event time = when the user clicked; wait up to {@code bound} for clicks that arrive out of order. */
    public static WatermarkStrategy<Click> boundedOutOfOrder(Duration bound) {
        return WatermarkStrategy.<Click>forBoundedOutOfOrderness(bound)
                .withTimestampAssigner((click, kafkaTimestamp) -> click.eventTime());
    }
}
