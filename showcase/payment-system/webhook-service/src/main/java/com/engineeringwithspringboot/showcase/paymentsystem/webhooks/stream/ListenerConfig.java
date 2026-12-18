package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * What happens when a change can't be stored. Usually the database is away: the same change is tried again every second
 * until it works, and its partition waits (Spring Kafka's default would give up after ten tries and lose it). A change
 * that can never be stored, because it can't be read or the database refuses it as data, would hold its partition for
 * good: it is logged with its place in the topic and passed over. The topic keeps it for 7 days, and the group can be
 * rewound to it once it can be read: that repeats nothing.
 */
@Configuration(proxyBeanMethods = false)
class ListenerConfig {

    private static final Logger log = LoggerFactory.getLogger(ListenerConfig.class);

    @Bean
    CommonErrorHandler retryUntilStored() {
        var handler = new DefaultErrorHandler(
                (record, e) -> log.error("change passed over, merchants are not told: {}-{} offset {}: {}", record.topic(),
                        record.partition(), record.offset(), reason(e)),
                new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(IntentChange.Unreadable.class, DataIntegrityViolationException.class);
        handler.setLogLevel(KafkaException.Level.WARN);
        return handler;
    }

    /** A database's message can quote the row, so only its kind is named. */
    private static String reason(Exception e) {
        var cause = NestedExceptionUtils.getMostSpecificCause(e);
        return cause instanceof IntentChange.Unreadable ? cause.getMessage() : cause.getClass().getSimpleName();
    }
}
