package com.engineeringwithspringboot.strava.live;

import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Who is live, in Redis: per athlete a hash (which activity, how far, how long) and the points in the order they
 * arrived. Both expire, so nobody has to clean up after a phone that died.
 */
@Component
class LiveSessions {

    enum State { RECORDING, PAUSED, FINISHED }

    record Update(String activityId, String type, State state, int distanceMeters, int movingSeconds,
                  List<LivePoint> points) {
    }

    /** {@code next}: the arrival to ask after in the next poll. */
    record View(String activityId, String type, State state, int distanceMeters, int movingSeconds,
                List<LivePoint> points, long next) {
    }

    private final RedisCommands<String, String> redis;
    private final Poll poll;
    private final LiveProperties properties;
    private final String add;
    private final String view;

    LiveSessions(RedisCommands<String, String> redis, Poll poll, LiveProperties properties) {
        this.redis = redis;
        this.poll = poll;
        this.properties = properties;
        this.add = script("live-add.lua");
        this.view = script("live-view.lua");
    }

    private static String script(String name) {
        try {
            return new ClassPathResource("live-service/" + name).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void update(String athleteId, Update update) {
        var args = new ArrayList<>(List.of(String.valueOf(properties.sessionTtl().toSeconds()),
                String.valueOf(properties.finishedTtl().toSeconds()), update.activityId, update.type,
                update.state.name(), String.valueOf(update.distanceMeters), String.valueOf(update.movingSeconds)));
        update.points.forEach(p -> args.add(p.member()));
        redis.eval(add, ScriptOutputType.VALUE, new String[] {session(athleteId), points(athleteId)},
                args.toArray(String[]::new));
    }

    /** What a friend sees. A cursor taken in another activity starts again from the beginning. */
    Optional<View> view(String athleteId, String activityId, long since) {
        List<String> answer = redis.eval(view, ScriptOutputType.MULTI,
                new String[] {session(athleteId), points(athleteId)}, activityId, String.valueOf(poll.after(since)));
        if (answer.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new View(answer.get(0), answer.get(1), State.valueOf(answer.get(2)),
                Integer.parseInt(answer.get(3)), Integer.parseInt(answer.get(4)),
                answer.stream().skip(6).map(LivePoint::of).toList(),
                new BigDecimal(answer.get(5)).longValueExact()));       // Redis may write a score as 1.7e+15
    }

    /** Every point received of one activity, in the order it was recorded (episode 9's ❌ builds the route of it). */
    List<LivePoint> pointsOf(String athleteId, String activityId) {
        if (!activityId.equals(redis.hget(session(athleteId), "activity"))) {
            return List.of();
        }
        return redis.zrange(points(athleteId), 0, -1).stream().map(LivePoint::of)
                .sorted(Comparator.comparingInt(LivePoint::seq)).toList();
    }

    private String session(String athleteId) {
        return properties.redis().prefix() + "session:" + athleteId;
    }

    private String points(String athleteId) {
        return properties.redis().prefix() + "points:" + athleteId;
    }
}
