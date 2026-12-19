package com.engineeringwithspringboot.strava.live;

import io.lettuce.core.api.sync.RedisCommands;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.AbstractConsumerSeekAware;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * A copy of who is friends with whom, from activity-service's compacted topic: a poll checks it without a call to
 * another service. The topic always holds every friendship, so the copy is read again from its start whenever it may be
 * gone: when an instance starts (each has a consumer group of its own), and when Redis has lost the marker that the
 * copy was made.
 */
@Component
class Friendships extends AbstractConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(Friendships.class);

    record Friendship(String athleteId, String friendId, boolean accepted) {
    }

    private final RedisCommands<String, String> redis;
    private final LiveProperties properties;
    private final JsonMapper json;

    Friendships(RedisCommands<String, String> redis, LiveProperties properties, JsonMapper json) {
        this.redis = redis;
        this.properties = properties;
        this.json = json;
    }

    @KafkaListener(topics = "${live.topics.friendships}",
            groupId = "#{'live-service-' + T(java.util.UUID).randomUUID()}")
    void onFriendship(String value) {
        var friendship = json.readValue(value, Friendship.class);
        if (friendship.accepted) {
            redis.sadd(key(friendship.athleteId), friendship.friendId);
        } else {
            redis.srem(key(friendship.athleteId), friendship.friendId);
        }
    }

    @Scheduled(fixedDelayString = "${live.friends-check}")
    void readAgainIfLost() {
        if (redis.exists(marker()) == 0 && !getTopicsAndCallbacks().isEmpty()) {
            redis.set(marker(), "made");
            seekToBeginning();
            log.info("reading every friendship again: Redis has no copy");
        }
    }

    private String marker() {
        return properties.redis().prefix() + "friends-copied";
    }

    boolean mayFollow(String viewerId, String athleteId) {
        return viewerId.equals(athleteId) || redis.sismember(key(athleteId), viewerId);
    }

    private String key(String athleteId) {
        return properties.redis().prefix() + "friends:" + athleteId;
    }
}
