package com.engineeringwithspringboot.newsaggregator.feed.article;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

/**
 * A record whose processing fails (Postgres or Redis unreachable, thumbnails ahead of their article) is retried in
 * place every half second until it succeeds: an article is never skipped. Unparseable records are skipped; they
 * can never succeed.
 */
@Configuration
class ListenerConfig {

    @Bean
    CommonErrorHandler retryInPlace() {
        var handler = new DefaultErrorHandler(new FixedBackOff(500, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(JacksonException.class);
        return handler;
    }
}
