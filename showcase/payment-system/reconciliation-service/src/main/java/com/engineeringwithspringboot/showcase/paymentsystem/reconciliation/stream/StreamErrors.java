package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.stream;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.DatabaseErrors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.FixedBackOff;

/**
 * When a change can't be recorded. While the database is the reason, it is tried again until the database is back: no
 * change may be lost. Anything else gets a few tries, an unusable record none; then the record is put aside in
 * {@code unusable_records} and the partition moves on.
 */
@Configuration(proxyBeanMethods = false)
class StreamErrors {

    private static final Logger log = LoggerFactory.getLogger(StreamErrors.class);
    private static final long PAUSE = 1000;

    @Bean
    CommonErrorHandler streamErrorHandler(JdbcClient jdbc) {
        var handler = new DefaultErrorHandler((record, error) -> putAside(jdbc, record, error), new FixedBackOff(PAUSE, 3));
        handler.setBackOffFunction((record, error) -> backOff(error));
        handler.addNotRetryableExceptions(UnusableRecord.class);
        return handler;
    }

    /** Null: the handler's own, a few tries. */
    static BackOff backOff(Throwable error) {
        return DatabaseErrors.unavailable(error) || DatabaseErrors.tooSlow(error)
                ? new FixedBackOff(PAUSE, FixedBackOff.UNLIMITED_ATTEMPTS) : null;
    }

    private static void putAside(JdbcClient jdbc, ConsumerRecord<?, ?> record, Exception error) {
        var cause = NestedExceptionUtils.getMostSpecificCause(error);
        var reason = cause instanceof UnusableRecord ? cause.getMessage() : cause.getClass().getSimpleName();
        jdbc.sql("""
                INSERT INTO unusable_records (topic, kafka_partition, kafka_offset, record_key, record_value, error)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""")
                .params(record.topic(), record.partition(), record.offset(), bytes(record.key()), bytes(record.value()),
                        reason).update();
        log.error("a change could not be recorded and was put aside: {}-{}@{}: {}", record.topic(), record.partition(),
                record.offset(), reason);
    }

    private static byte[] bytes(Object text) {
        return text == null ? null : text.toString().getBytes(UTF_8);
    }
}
