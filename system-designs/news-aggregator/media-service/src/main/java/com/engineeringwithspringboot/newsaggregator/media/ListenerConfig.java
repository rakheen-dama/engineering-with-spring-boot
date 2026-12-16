package com.engineeringwithspringboot.newsaggregator.media;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

/**
 * A record whose processing fails (object storage or the database unreachable) is retried in place every second
 * until it succeeds: no article loses its thumbnails to a blip. Unparseable records are skipped; they can never
 * succeed.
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
