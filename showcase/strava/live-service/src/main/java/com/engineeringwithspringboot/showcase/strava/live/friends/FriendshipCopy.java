package com.engineeringwithspringboot.showcase.strava.live.friends;

import com.engineeringwithspringboot.showcase.strava.live.LiveProperties;
import com.engineeringwithspringboot.showcase.strava.live.friends.Friendship.Unreadable;
import com.engineeringwithspringboot.showcase.strava.live.friends.Friendships.Begin;
import com.engineeringwithspringboot.showcase.strava.live.redis.Redis;
import com.engineeringwithspringboot.showcase.strava.live.support.OutageLog;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes the copy of the friendships if Redis has none: the first start, or it lost its memory. The topic is read from its
 * first event to where it ends once our token is in Redis. The listener has what comes after, and if Redis loses its
 * memory meanwhile the token is gone and nothing is marked whole: the next look starts again.
 */
@Component
class FriendshipCopy {

    private static final Logger log = LoggerFactory.getLogger(FriendshipCopy.class);
    private static final Duration READING_TAKES_AT_MOST = Duration.ofSeconds(30);
    private static final Duration KAFKA_ANSWERS_WITHIN = Duration.ofSeconds(5);

    private final Friendships friendships;
    private final ConsumerFactory<?, ?> consumers;
    private final JsonMapper json;
    private final String topic;
    private final OutageLog outages = new OutageLog(log, "Kafka, for the copy of the friendships,");

    FriendshipCopy(Friendships friendships, ConsumerFactory<?, ?> consumers, JsonMapper json, LiveProperties properties) {
        this.friendships = friendships;
        this.consumers = consumers;
        this.json = json;
        this.topic = properties.topics().friendships();
    }

    @Scheduled(fixedDelayString = "${live.copy-check-every}")
    void copyIfMissing() {
        try {
            if (friendships.begin() == Begin.OURS) {
                copy();
            }
        } catch (Redis.Away e) {
            // said in the log by Redis; the next look is soon
        }
    }

    private void copy() {
        boolean ended = false;
        try {
            var newest = readTopic();
            outages.answered();
            friendships.keep(newest);
            ended = true;
            if (friendships.markWhole()) {
                log.info("{} friendships copied from the topic", newest.size());
            } else {
                log.info("Redis lost its memory while the friendships were copied: again");
            }
        } catch (NotThereYet e) {
            outages.answered();                                 // Kafka answered: activity-service makes the topic at its start
        } catch (KafkaException e) {
            outages.failed(e);
        } finally {
            if (!ended) {
                friendships.giveUp();                        // or the next look, of any instance, waits for the token to expire
            }
        }
    }

    private Collection<Friendship> readTopic() {
        var newest = new HashMap<String, Friendship>();
        try (var consumer = consumers.createConsumer("live-service-copy", "copy")) {
            var partitions = partitions(consumer);
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var ends = consumer.endOffsets(partitions, KAFKA_ANSWERS_WITHIN);
            long deadline = System.nanoTime() + READING_TAKES_AT_MOST.toNanos();
            while (!reached(consumer, ends)) {
                if (System.nanoTime() > deadline) {
                    throw new KafkaException("the friendships couldn't be read in " + READING_TAKES_AT_MOST.toSeconds() + " s");
                }
                for (var event : consumer.poll(Duration.ofMillis(200))) {
                    try {
                        var said = Friendship.read(json, (String) event.value());
                        newest.merge(said.athleteId() + "|" + said.friendId(), said, (a, b) -> a.version() >= b.version() ? a : b);
                    } catch (Unreadable e) {
                        log.error("{}-{} offset {} can't be read and is skipped: {}", event.topic(), event.partition(),
                                event.offset(), e.getMessage());
                    }
                }
            }
        }
        return newest.values();
    }

    private List<TopicPartition> partitions(Consumer<?, ?> consumer) {
        var known = consumer.partitionsFor(topic, KAFKA_ANSWERS_WITHIN);
        if (known == null || known.isEmpty()) {
            throw new NotThereYet();
        }
        return known.stream().map(p -> new TopicPartition(p.topic(), p.partition())).toList();
    }

    /** No outage: nothing is copied until the topic is there. */
    private static final class NotThereYet extends RuntimeException {
        NotThereYet() {
            super("the topic isn't there yet", null, false, false);
        }
    }

    private static boolean reached(Consumer<?, ?> consumer, Map<TopicPartition, Long> ends) {
        return ends.entrySet().stream().allMatch(end -> consumer.position(end.getKey(), KAFKA_ANSWERS_WITHIN) >= end.getValue());
    }
}
