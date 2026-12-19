package com.engineeringwithspringboot.strava.activity.shard;

import com.engineeringwithspringboot.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.strava.activity.ActivityProperties.Sharding;
import com.engineeringwithspringboot.strava.activity.domain.ActivityIds;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Episode 7: which shard holds what. An athlete's profile and friendships are always on the athlete's shard; where an
 * activity goes is the option:
 * <ul>
 *   <li>{@code athlete}: with its athlete. Uploads spread over the shards, and one athlete's activities are on one.
 *   <li>{@code day} ❌: by the day it was started (the UUIDv7 id carries it). Every upload of today, and nearly every
 *       read, goes to today's shard.
 * </ul>
 * Modulo is enough while the number of shards is fixed; adding one is core-concepts/consistent-hashing's subject.
 */
@Component
public class Shards {

    private final List<Shard> shards;
    private final Sharding sharding;

    Shards(ShardDatabases databases, ActivityProperties properties) {
        this.shards = databases.all();
        this.sharding = properties.sharding();
    }

    public List<Shard> all() {
        return shards;
    }

    public Shard ofAthlete(String athleteId) {
        return shards.get((int) Long.remainderUnsigned(hash(athleteId), shards.size()));
    }

    public Shard ofActivity(String athleteId, UUID activityId) {
        return switch (sharding) {
            case ATHLETE -> ofAthlete(athleteId);
            case DAY -> {
                long day = ActivityIds.startOf(activityId).toEpochMilli() / Duration.ofDays(1).toMillis();
                yield shards.get((int) (day % shards.size()));
            }
        };
    }

    /** The shards that can hold activities of these athletes, each with the athletes to ask it for. */
    public Map<Integer, List<String>> holdingActivitiesOf(Collection<String> athletes) {
        return switch (sharding) {
            case ATHLETE -> athletes.stream().collect(Collectors.groupingBy(a -> ofAthlete(a).index(), TreeMap::new,
                    Collectors.toList()));
            case DAY -> shards.stream().collect(Collectors.toMap(Shard::index, s -> List.copyOf(athletes)));
        };
    }

    private static long hash(String key) {
        try {
            return ByteBuffer.wrap(MessageDigest.getInstance("MD5").digest(key.getBytes(StandardCharsets.UTF_8)))
                    .getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
