package com.engineeringwithspringboot.showcase.digitalwallet.notification.movements;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.NotificationProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.movements.Movement.Unreadable;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * What happens when an event can't be stored. Usually the database is away: the same event is tried every second until it
 * works, and its partition waits (Spring Kafka's default gives up after ten tries, and the person is never told). An
 * event that can never be stored, because it can't be read or the database refuses it as data, would hold its partition
 * for good: it goes to the dead-letter topic at once, byte for byte, with the reason in a header, and the partition
 * moves on. If that topic can't be written, the partition waits for it too.
 */
@Configuration(proxyBeanMethods = false)
class ListenerConfig {

    /** Trying again is of no use. */
    static boolean never(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof Unreadable || cause instanceof DataIntegrityViolationException) {
                return true;
            }
        }
        return false;
    }

    @Bean
    CommonErrorHandler untilStored(KafkaTemplate<?, ?> template, NotificationProperties properties, Trouble trouble) {
        var setAside = new DeadLetterPublishingRecoverer(template,
                (record, _) -> new TopicPartition(properties.topic().deadLetter(), record.partition()));
        setAside.excludeHeader(HeadersToAdd.EXCEPTION, HeadersToAdd.EX_CAUSE, HeadersToAdd.EX_MSG, HeadersToAdd.EX_STACKTRACE);
        setAside.addHeadersFunction((_, e) -> new RecordHeaders().add("reason", Trouble.reason(e).getBytes(UTF_8)));
        var handler = new DefaultErrorHandler(setAside, new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(Unreadable.class, DataIntegrityViolationException.class);
        handler.setRetryListeners(trouble);
        handler.setLogLevel(KafkaException.Level.DEBUG);            // Trouble says it, once
        return handler;
    }
}
