package com.engineeringwithspringboot.showcase.strava.live.sessions;

import com.engineeringwithspringboot.showcase.strava.live.LiveProperties;
import com.engineeringwithspringboot.showcase.strava.live.redis.Keys;
import com.engineeringwithspringboot.showcase.strava.live.redis.Redis;
import com.engineeringwithspringboot.showcase.strava.live.redis.Script;
import com.engineeringwithspringboot.showcase.strava.live.support.Refused;
import com.engineeringwithspringboot.showcase.strava.live.support.Refused.Code;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** Who is out, in Redis (contracts/redis.md). Sessions expire, so nobody has to clean up after a phone that died. */
@Component
class LiveSessions {

    private static final Script ADD = Script.named("live-add");
    private static final Script VIEW = Script.named("live-view");
    private static final Script FRIENDS = Script.named("friends-of");
    private static final Script OUT = Script.named("friends-out");

    /**
     * Polls that read from Redis at once. A first poll of the longest recording is 2 MB, which Redis keeps until we have taken
     * it. A hundred at once made it miss its second, and the connection that everybody shares was given up.
     */
    private static final int READ_AT_ONCE = 4;
    private static final long WAIT = 1_000;                // ms

    private final Semaphore reading = new Semaphore(READ_AT_ONCE, true);
    private final Redis redis;
    private final LiveProperties properties;

    LiveSessions(Redis redis, LiveProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    void update(String athlete, LiveUpdate update) {
        var arguments = new ArrayList<>(List.of(Long.toString(properties.sessionTtl().toSeconds()),
                Long.toString(properties.finishedTtl().toSeconds()), update.activityId().toString(), update.type().name(),
                update.state().name(), update.distanceMeters().toString(), update.movingSeconds().toString()));
        arguments.addAll(update.points().members());
        redis.run(ADD, List.of(Keys.session(athlete), Keys.points(athlete)), arguments);
    }

    /** What is new since the cursor. One taken in another activity means nothing in this one, which begins at its start. */
    LiveView view(String viewer, String athlete, UUID activity, long since) {
        if (!mayRead()) {
            throw new Refused(Code.BUSY);
        }
        try {
            return read(viewer, athlete, activity, since);
        } finally {
            reading.release();
        }
    }

    private boolean mayRead() {
        try {
            return reading.tryAcquire(WAIT, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private LiveView read(String viewer, String athlete, UUID activity, long since) {
        var answer = redis.run(VIEW, List.of(Keys.COPIED, Keys.friends(athlete), Keys.friends(viewer), Keys.session(athlete),
                Keys.points(athlete)), List.of(athlete, viewer, activity == null ? "" : activity.toString(), Long.toString(since)));
        switch (answer.getFirst()) {
            case "being-rebuilt" -> throw new Refused(Code.BEING_REBUILT);
            case "not-live" -> throw new Refused(Code.NOT_LIVE);
            default -> { }
        }
        return new LiveView(UUID.fromString(answer.get(2)), ActivityType.valueOf(answer.get(3)), LiveState.valueOf(answer.get(4)),
                Integer.parseInt(answer.get(5)), Integer.parseInt(answer.get(6)), LivePoints.of(answer.subList(9, answer.size())),
                new BigDecimal(answer.get(8)).longValueExact(),                 // Redis may write a score as 1.7e+15
                time(answer.get(7)), time(answer.get(1)));
    }

    FriendsOut friendsOut(String athlete) {
        var friends = known(redis.run(FRIENDS, List.of(Keys.COPIED, Keys.friends(athlete)), List.of()));
        var keys = new ArrayList<>(List.of(Keys.COPIED, Keys.friends(athlete)));
        var arguments = new ArrayList<>(List.of(athlete));
        friends.stream().skip(1).sorted().forEach(friend -> {
            keys.addAll(List.of(Keys.friends(friend), Keys.session(friend)));
            arguments.add(friend);
        });
        var answer = known(redis.run(OUT, keys, arguments));
        var out = new ArrayList<FriendsOut.Out>();
        for (int i = 2; i < answer.size(); i += 7) {
            out.add(new FriendsOut.Out(answer.get(i), UUID.fromString(answer.get(i + 1)), ActivityType.valueOf(answer.get(i + 2)),
                    LiveState.valueOf(answer.get(i + 3)), Integer.parseInt(answer.get(i + 4)), Integer.parseInt(answer.get(i + 5)),
                    time(answer.get(i + 6))));
        }
        return new FriendsOut(out, time(answer.get(1)));
    }

    private static List<String> known(List<String> answer) {
        if (answer.getFirst().equals("being-rebuilt")) {
            throw new Refused(Code.BEING_REBUILT);
        }
        return answer;
    }

    private static Instant time(String millis) {
        return Instant.ofEpochMilli(Long.parseLong(millis));
    }
}
