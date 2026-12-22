package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import com.engineeringwithspringboot.showcase.strava.leaderboard.efforts.ActivityEvent.Unreadable;
import com.engineeringwithspringboot.showcase.strava.leaderboard.redis.Redis;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.DatabaseLog;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.RetryListener;
import org.springframework.util.backoff.FixedBackOff;

/**
 * An event that can't be applied now is tried every second until it can, and its partition waits: passed over, the activity
 * would never count. One that can never be read, or that the database refuses as data, is logged without its content and
 * skipped.
 */
@Configuration(proxyBeanMethods = false)
class ListenerConfig {

    private static final Logger log = LoggerFactory.getLogger(ActivityListener.class);
    private static final int SAID_EVERY = 60;                                // tries, a second apart

    @Bean
    DefaultErrorHandler untilApplied(DatabaseLog database) {
        var handler = new DefaultErrorHandler((event, e) -> log.error("{}-{} offset {} can't be read and is skipped: {}",
                event.topic(), event.partition(), event.offset(), reason(e)),
                new FixedBackOff(1_000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(Unreadable.class, DataIntegrityViolationException.class);
        handler.setLogLevel(KafkaException.Level.DEBUG);                     // said here instead
        handler.setRetryListeners(new RetryListener() {
            @Override
            public void failedDelivery(ConsumerRecord<?, ?> event, Exception e, int attempt) {
                var cause = NestedExceptionUtils.getMostSpecificCause(e);
                if (DatabaseErrors.unavailable(e)) {
                    database.failed(e);
                } else if (!(cause instanceof Unreadable) && !(cause instanceof Redis.Away) && !DatabaseErrors.tooSlow(e)
                        && attempt % SAID_EVERY == 1) {
                    log.error("{}-{} offset {} can't be applied, try {}; its partition waits: {}", event.topic(),
                            event.partition(), event.offset(), attempt, reason(e));
                }
            }
        });
        return handler;
    }

    /** A database's message can quote the row, so only its kind is named. */
    private static String reason(Exception e) {
        var cause = NestedExceptionUtils.getMostSpecificCause(e);
        return cause instanceof Unreadable ? cause.getMessage() : cause.getClass().getSimpleName();
    }
}
