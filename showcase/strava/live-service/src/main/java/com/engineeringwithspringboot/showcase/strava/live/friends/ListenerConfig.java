package com.engineeringwithspringboot.showcase.strava.live.friends;

import com.engineeringwithspringboot.showcase.strava.live.friends.Friendship.Unreadable;
import com.engineeringwithspringboot.showcase.strava.live.redis.Redis;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.RetryListener;
import org.springframework.util.backoff.FixedBackOff;

/**
 * An event that can't be kept now is tried every second until it can, and its partition waits: passed over, somebody who was
 * turned away could go on looking. One that can never be read is logged without its content and skipped.
 */
@Configuration(proxyBeanMethods = false)
class ListenerConfig {

    private static final Logger log = LoggerFactory.getLogger(FriendshipListener.class);
    private static final int SAID_EVERY = 60;                                // tries, a second apart

    @Bean
    DefaultErrorHandler untilKept() {
        var handler = new DefaultErrorHandler((event, e) -> log.error("{}-{} offset {} can't be read and is skipped: {}",
                event.topic(), event.partition(), event.offset(), NestedExceptionUtils.getMostSpecificCause(e).getMessage()),
                new FixedBackOff(1_000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(Unreadable.class);
        handler.setLogLevel(KafkaException.Level.DEBUG);                     // said here instead
        handler.setRetryListeners(new RetryListener() {
            @Override
            public void failedDelivery(ConsumerRecord<?, ?> event, Exception e, int attempt) {
                var cause = NestedExceptionUtils.getMostSpecificCause(e);
                if (!(cause instanceof Unreadable) && !(cause instanceof Redis.Away) && attempt % SAID_EVERY == 1) {
                    log.error("{}-{} offset {} can't be kept, try {}; its partition waits", event.topic(), event.partition(),
                            event.offset(), attempt, e);
                }
            }
        });
        return handler;
    }
}
