package com.engineeringwithspringboot.digitalwallet.notification;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * A notice that can't be stored (the database is down) is retried in place, with backoff, until it can: never
 * skipped. Spring Kafka's default handler gives up after ten quick tries, logs the record and commits past it, and
 * the notification would be lost. Retrying in place holds up the partition behind it; for notifications that wait is
 * acceptable, a lost one isn't.
 */
@Configuration
class ListenerConfig {

    @Bean
    CommonErrorHandler errorHandler() {
        var backOff = new ExponentialBackOff(200, 2.0);
        backOff.setMaxInterval(10_000);          // and no max elapsed time: retried until it is stored
        return new DefaultErrorHandler(backOff);
    }
}
