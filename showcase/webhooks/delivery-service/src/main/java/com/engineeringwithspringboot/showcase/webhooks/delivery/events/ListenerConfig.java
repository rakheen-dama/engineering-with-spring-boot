package com.engineeringwithspringboot.showcase.webhooks.delivery.events;

import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

/**
 * A record whose processing fails is retried in place, every second, until it succeeds: an event is never skipped.
 * (Spring Kafka's default gives up after ten tries and moves on, which would lose the event.) The price: the
 * partition waits behind it, which is why the consumer only reads this service's own database (no calls to other
 * services or to merchants), and a database outage only pauses it.
 * <p>
 * A record that can never succeed would hold its partition for good: one that doesn't parse, or one the database
 * refuses as data (a NUL character in a text value, review of #63). Those go to the topic's dead-letter topic
 * ({@code <topic>.dlt}, same partition count, see {@link ConsumedTopics}) with the error in its headers, and the
 * partition moves on. Nothing is lost: an operator can read, fix and re-publish them.
 */
@Configuration
class ListenerConfig {

    static String deadLetters(String topic) {
        return topic + ".dlt";
    }

    @Bean
    CommonErrorHandler retryInPlace(KafkaTemplate<Object, Object> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, e) -> new TopicPartition(deadLetters(record.topic()), record.partition()));
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(JacksonException.class, DataIntegrityViolationException.class);
        return handler;
    }
}
