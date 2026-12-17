package com.engineeringwithspringboot.showcase.webhooks.delivery.events;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

/**
 * A record whose processing fails is retried in place, every second, until it succeeds: an event is never skipped.
 * (Spring Kafka's default gives up after ten tries and moves on, which would lose the event.) The price: the
 * partition waits behind it, which is why the consumer only reads this service's own database (no calls to other
 * services or to merchants). Unparseable records are skipped; they can never succeed.
 */
@Configuration
class ListenerConfig {

    @Bean
    CommonErrorHandler retryInPlace() {
        var handler = new DefaultErrorHandler(new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(JacksonException.class);
        return handler;
    }
}
