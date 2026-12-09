package com.engineeringwithspringboot.flink.fraud;

import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.JsonSchema;
import java.time.Duration;
import org.apache.flink.api.common.eventtime.Watermark;
import org.apache.flink.api.common.eventtime.WatermarkGenerator;
import org.apache.flink.api.common.eventtime.WatermarkOutput;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.cep.CEP;
import org.apache.flink.connector.base.DeliveryGuarantee;
import org.apache.flink.connector.kafka.sink.KafkaRecordSerializationSchema;
import org.apache.flink.connector.kafka.sink.KafkaSink;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.WindowAssigner;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;

/**
 * Episode 9: the lesson's fraud detector as one job. Transactions joined with account owners; a
 * velocity check over a window; a "small then large" pattern with CEP; alerts de-duplicated and
 * written to Kafka exactly once. The strategies differ only in the velocity window.
 */
final class FraudDetection {

    private FraudDetection() {
    }

    static void define(StreamExecutionEnvironment env, JobContext ctx, WindowAssigner<Object, TimeWindow> velocityWindows) {
        define(env, ctx, velocityWindows, LargePayments.over(Rule.DEFAULT_LARGE_PAYMENT));
    }

    static void define(StreamExecutionEnvironment env, JobContext ctx, WindowAssigner<Object, TimeWindow> velocityWindows,
                       LargePayments largePayments) {
        var transactions = env.fromSource(source(ctx, FraudJob.transactions(ctx), Transaction.class),
                WatermarkStrategy.<Transaction>forBoundedOutOfOrderness(Duration.ofSeconds(10))
                        .withTimestampAssigner((tx, kafkaTimestamp) -> tx.eventTime()),
                "transactions").uid("transactions");
        var accounts = env.fromSource(source(ctx, FraudJob.accounts(ctx), Account.class),
                referenceData(), "accounts").uid("accounts");

        var payments = transactions.keyBy(Transaction::accountId)
                .connect(accounts.keyBy(Account::accountId))
                .process(new EnrichWithOwner()).name("enrich").uid("enrich");

        var velocity = largePayments.select(env, ctx, payments)
                .keyBy(Payment::accountId)
                .window(velocityWindows)
                .process(new VelocityCheck()).name("velocity").uid("velocity");

        var patterns = CEP.pattern(payments.keyBy(Payment::cardId), SmallThenLarge.PATTERN)
                .inEventTime()
                .process(new SmallThenLarge.ToAlert()).name("small then large").uid("small-then-large");

        velocity.union(patterns)
                .keyBy(Alert::alertId)
                .process(new FirstAlertOnly()).name("dedupe alerts").uid("dedupe-alerts")
                .sinkTo(alertsSink(ctx)).name("alerts").uid("alerts");
    }

    /** Episode 9b: the rules topic, read as reference data like the accounts. */
    static DataStream<Rule> rules(StreamExecutionEnvironment env, JobContext ctx) {
        return env.fromSource(source(ctx, FraudJob.rules(ctx), Rule.class), referenceData(), "rules").uid("rules");
    }

    private static <T> KafkaSource<T> source(JobContext ctx, String topic, Class<T> type) {
        return KafkaSource.<T>builder()
                .setBootstrapServers(ctx.kafkaBootstrap())
                .setTopics(topic)
                .setGroupId(ctx.groupId())
                .setStartingOffsets(OffsetsInitializer.earliest())
                .setValueOnlyDeserializer(new JsonSchema<>(type))
                .build();
    }

    /**
     * Accounts (and rules) are not events in time. Their source declares "no event time to wait for" (the maximum
     * watermark), or the join, which takes the smaller watermark of its two inputs, would hold every
     * window downstream open forever.
     */
    private static <T> WatermarkStrategy<T> referenceData() {
        return WatermarkStrategy.forGenerator(context -> new WatermarkGenerator<>() {
            @Override
            public void onEvent(T event, long timestamp, WatermarkOutput output) {
            }

            @Override
            public void onPeriodicEmit(WatermarkOutput output) {
                output.emitWatermark(new Watermark(Long.MAX_VALUE));
            }
        });
    }

    private static KafkaSink<Alert> alertsSink(JobContext ctx) {
        return KafkaSink.<Alert>builder()
                .setBootstrapServers(ctx.kafkaBootstrap())
                .setDeliveryGuarantee(DeliveryGuarantee.EXACTLY_ONCE)
                .setTransactionalIdPrefix(ctx.runId() + "-alerts")
                .setProperty("transaction.timeout.ms", "600000")
                .setRecordSerializer(KafkaRecordSerializationSchema.<Alert>builder()
                        .setTopic(FraudJob.alerts(ctx))
                        .setValueSerializationSchema(new JsonSchema<>(Alert.class))
                        .build())
                .build();
    }
}
