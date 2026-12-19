package com.engineeringwithspringboot.strava.live;

import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * A copy of who lets whom see them, from activity-service's compacted topic: a poll checks it without a call to another
 * service. The listener keeps it up to date. If Redis has none (the first start, or it lost its memory), the whole topic
 * is read and only its outcome is written: on the way through the history, somebody who was turned away since would be
 * a friend again for a moment. Until the copy is whole, nobody may follow anybody else.
 */
@Component
class Friendships {

    private static final Logger log = LoggerFactory.getLogger(Friendships.class);
    private static final Duration READING_TAKES_AT_MOST = Duration.ofSeconds(30);

    record Friendship(String athleteId, String friendId, boolean accepted) {
    }

    private record Newest(Friendship friendship, long offset) {
    }

    private final RedisCommands<String, String> redis;
    private final LiveProperties properties;
    private final JsonMapper json;
    private final ConsumerFactory<String, String> consumers;
    private final String set = Scripts.read("friend-set.lua");

    Friendships(RedisCommands<String, String> redis, LiveProperties properties, JsonMapper json,
                ConsumerFactory<String, String> consumers) {
        this.redis = redis;
        this.properties = properties;
        this.json = json;
        this.consumers = consumers;
    }

    @KafkaListener(topics = "${live.topics.friendships}", groupId = "${live.group}")
    void onFriendship(ConsumerRecord<String, String> event) {
        write(new Newest(json.readValue(event.value(), Friendship.class), event.offset()));
    }

    boolean mayFollow(String viewerId, String athleteId) {
        if (viewerId.equals(athleteId)) {
            return true;
        }
        var newest = redis.hget(key(athleteId), viewerId);
        return newest != null && newest.endsWith(":1") && redis.exists(marker()) == 1;
    }

    @Scheduled(fixedDelayString = "${live.friends-check}")
    void copyIfMissing() {
        if (redis.exists(marker()) == 1) {
            return;
        }
        var newest = readTopic();
        newest.values().forEach(this::write);
        redis.set(marker(), "whole");                      // last: a copy that was interrupted is made again
        log.info("{} friendships copied from the topic", newest.size());
    }

    /** The newest event of every pair, up to where the topic ends now; the listener has what comes after. */
    private Map<String, Newest> readTopic() {
        var newest = new HashMap<String, Newest>();
        var partition = new TopicPartition(properties.topics().friendships(), 0);      // it has one (LiveConfig)
        var deadline = Instant.now().plus(READING_TAKES_AT_MOST);
        try (var consumer = consumers.createConsumer(properties.group() + "-copy", null)) {
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            long end = consumer.endOffsets(List.of(partition)).get(partition);
            while (consumer.position(partition) < end) {
                if (Instant.now().isAfter(deadline)) {
                    throw new IllegalStateException("the friendships could not be read in " + READING_TAKES_AT_MOST);
                }
                for (var event : consumer.poll(Duration.ofMillis(200))) {
                    newest.put(event.key(), new Newest(json.readValue(event.value(), Friendship.class), event.offset()));
                }
            }
        }
        return newest;
    }

    private void write(Newest newest) {
        var friendship = newest.friendship;
        redis.eval(set, ScriptOutputType.STATUS, new String[] {key(friendship.athleteId)}, friendship.friendId,
                String.valueOf(newest.offset), friendship.accepted ? "1" : "0");
    }

    private String key(String athleteId) {
        return properties.redis().prefix() + "friends:" + athleteId;
    }

    private String marker() {
        return properties.redis().prefix() + "friends-copied";
    }
}
