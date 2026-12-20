package com.engineeringwithspringboot.showcase.strava.live.friends;

import com.engineeringwithspringboot.showcase.strava.live.redis.Keys;
import com.engineeringwithspringboot.showcase.strava.live.redis.Redis;
import com.engineeringwithspringboot.showcase.strava.live.redis.Script;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** The copy of the friendships in Redis, and the marker that says it is whole (contracts/redis.md). */
@Component
class Friendships {

    static final Duration COPYING_HOLDS = Duration.ofMinutes(1);
    private static final int AT_ONCE = 500;

    enum Begin { WHOLE, BUSY, OURS }

    private static final List<String> MARKS = List.of(Keys.COPIED, Keys.COPYING);
    private static final Script SET = Script.named("friends-set");
    private static final Script BEGIN = Script.named("copy-begin");
    private static final Script END = Script.named("copy-end");

    private final Redis redis;
    private final String token = UUID.randomUUID().toString();       // one copy at a time in this process

    Friendships(Redis redis) {
        this.redis = redis;
    }

    /** Keeps each if it is newer than what is there. */
    void keep(Collection<Friendship> friendships) {
        friendships.stream().collect(Collectors.groupingBy(Friendship::athleteId)).forEach((athlete, said) -> {
            for (int from = 0; from < said.size(); from += AT_ONCE) {
                var arguments = new ArrayList<String>();
                for (var f : said.subList(from, Math.min(from + AT_ONCE, said.size()))) {
                    arguments.addAll(List.of(f.friendId(), f.version().toString(), f.accepted() ? "1" : "0"));
                }
                redis.run(SET, List.of(Keys.friends(athlete)), arguments);
            }
        });
    }

    Begin begin() {
        return switch (redis.run(BEGIN, MARKS, List.of(token, Long.toString(COPYING_HOLDS.toMillis()))).getFirst()) {
            case "whole" -> Begin.WHOLE;
            case "busy" -> Begin.BUSY;
            default -> Begin.OURS;
        };
    }

    /** False if Redis lost its memory since {@link #begin}: then nothing is marked. */
    boolean markWhole() {
        return redis.run(END, MARKS, List.of(token, "1")).getFirst().equals("marked");
    }

    void giveUp() {
        redis.run(END, MARKS, List.of(token, "0"));
    }
}
