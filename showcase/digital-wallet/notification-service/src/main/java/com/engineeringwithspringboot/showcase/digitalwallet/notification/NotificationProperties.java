package com.engineeringwithspringboot.showcase.digitalwallet.notification;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param retention how long a notification is kept, counted from when it was stored */
@ConfigurationProperties("notification")
public record NotificationProperties(Topic topic, Duration retention, Duration retentionEvery) {

    /** How long the topic keeps events (contracts/events.md). */
    public static final Duration EVENTS_KEPT = Duration.ofDays(7);

    /** @param declareEvery how long to wait between two tries to declare the topics, until one works */
    public record Topic(String name, String deadLetter, boolean create, int partitions, short replicas,
                        Duration declareEvery) {
    }

    public NotificationProperties {
        if (retention.compareTo(EVENTS_KEPT) <= 0) {
            throw new IllegalArgumentException("notification.retention must be longer than the 7 days the topic keeps "
                    + "events: an event read again after its notification was deleted would be told again");
        }
    }
}
