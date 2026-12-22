package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

import com.engineeringwithspringboot.showcase.strava.leaderboard.LeaderboardProperties;
import com.engineeringwithspringboot.showcase.strava.leaderboard.redis.Redis;
import com.engineeringwithspringboot.showcase.strava.leaderboard.redis.Script;
import io.lettuce.core.api.sync.RedisServerCommands;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Writes boards, from inside the transaction that computed them, while it holds its locks. Redis may carry out a command
 * long after its sender gave up (it stood still, or the network did), and by then somebody else may have written newer
 * metres. So every write has a latest moment, and when its outcome isn't known the locks are kept until that has passed.
 */
@Component
public class BoardWriter {

    private static final int AT_ONCE = 500;
    private static final String BUILDING = "board:building";
    static final String BUILT = "board:built";

    private static final Script PUT = Script.named("board-put");
    private static final Script END = Script.named("rebuild-end");

    private final Redis redis;
    private final Duration holds;

    BoardWriter(Redis redis, LeaderboardProperties properties) {
        this.redis = redis;
        this.holds = properties.redis().timeout();
    }

    /** For an event. */
    public void put(List<Score> scores) {
        put("", scores);
    }

    boolean built() {
        return redis.ask(commands -> commands.exists(BUILT)) == 1;
    }

    void begin(String token) {
        redis.ask(commands -> commands.set(BUILDING, token));
    }

    /** False if Redis lost its memory since {@link #begin}: what was written before that is gone. */
    boolean put(String token, List<Score> scores) {
        for (int from = 0; from < scores.size(); from += AT_ONCE) {
            if (!putAtOnce(token, scores.subList(from, Math.min(from + AT_ONCE, scores.size())))) {
                return false;
            }
        }
        return true;
    }

    boolean end(String token) {
        return redis.run(END, List.of(BUILT, BUILDING), List.of(token)).getFirst().equals("marked");
    }

    private boolean putAtOnce(String token, List<Score> scores) {
        long now = redisNow();
        long asked = System.nanoTime();
        var keys = new ArrayList<>(List.of(BUILDING));
        var arguments = new ArrayList<>(List.of(Long.toString(now + holds.toMillis()), token));
        for (var score : scores) {
            var expires = score.board().expires();
            keys.add(score.board().key());
            arguments.addAll(List.of(score.athleteId(), Long.toString(score.metres()),
                    expires == null ? "" : Long.toString(expires.toEpochMilli())));
        }
        try {
            return switch (redis.run(PUT, keys, arguments).getFirst()) {
                case "late" -> throw new Redis.Away("took too long");
                case "lost" -> false;
                default -> true;
            };
        } catch (Redis.Away e) {
            waitUntil(asked + holds.toNanos());
            throw e;
        }
    }

    private long redisNow() {
        var time = redis.ask(RedisServerCommands::time);                     // seconds, microseconds
        return Long.parseLong(time.get(0)) * 1_000 + Long.parseLong(time.get(1)) / 1_000;
    }

    private static void waitUntil(long nanoTime) {
        try {
            TimeUnit.NANOSECONDS.sleep(nanoTime - System.nanoTime());        // not at all if that has passed
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
