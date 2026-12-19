package com.engineeringwithspringboot.strava.leaderboard.board;

import com.engineeringwithspringboot.strava.leaderboard.LeaderboardProperties;
import com.engineeringwithspringboot.strava.leaderboard.effort.Effort;
import io.lettuce.core.ZRange;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.stereotype.Component;

/**
 * The boards in Redis: sorted sets of athletes by metres. Per type and region ({@code world} or a country) there is
 * one for all time and one per day. Days are kept for a month, the longest window (episode 12).
 */
@Component
public class Boards {

    public static final String WORLD = "world";
    /** The month window's 30 days, and a day to spare. */
    public static final int DAYS_KEPT = 31;

    private final RedisCommands<String, String> redis;
    private final String prefix;
    private final InstantSource clock;

    Boards(RedisCommands<String, String> redis, LeaderboardProperties properties, InstantSource clock) {
        this.redis = redis;
        this.prefix = properties.redis().prefix();
        this.clock = clock;
    }

    public String total(String type, String region) {
        return prefix + "total:" + type + ":" + region;
    }

    public String day(String type, String region, LocalDate day) {
        return prefix + "day:" + type + ":" + region + ":" + day;
    }

    /** The regions an effort counts in. */
    public static List<String> regions(Effort effort) {
        return List.of(WORLD, effort.country());
    }

    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    public boolean keeps(LocalDate day) {
        return day.isAfter(today().minusDays(DAYS_KEPT));
    }

    /** Puts an athlete at exactly this many metres. Doing it again changes nothing. */
    public void set(String board, String athleteId, long metres) {
        if (metres == 0) {
            redis.zrem(board, athleteId);
        } else {
            redis.zadd(board, metres, athleteId);
        }
    }

    public void add(String board, String athleteId, long metres) {
        redis.zincrby(board, metres, athleteId);
    }

    /** A day's board goes once no window reaches back to it. */
    public void expire(String board, LocalDate day) {
        Instant end = day.plusDays(DAYS_KEPT + 1).atStartOfDay(ZoneOffset.UTC).toInstant();
        // Relative, by this service's clock: the contracts move it.
        redis.expire(board, Duration.between(clock.instant(), end));
    }

    public List<Entry> top(String board, int k) {
        return redis.zrangeWithScores(board, ZRange.byIndex(0, k - 1).rev()).stream()
                .map(e -> new Entry(e.getValue(), (long) e.getScore())).toList();
    }

    /** 0 for the leader; empty if the athlete isn't on the board. */
    public OptionalLong rank(String board, String athleteId) {
        var rank = redis.zrevrank(board, athleteId);
        return rank == null ? OptionalLong.empty() : OptionalLong.of(rank);
    }

    public long metres(String board, String athleteId) {
        var score = redis.zscore(board, athleteId);
        return score == null ? 0 : score.longValue();
    }

    /** Whether the boards are there at all: a Redis that lost its memory has no marker. */
    public boolean built() {
        return redis.exists(prefix + "built") == 1;
    }

    public void markBuilt() {
        redis.set(prefix + "built", clock.instant().toString());
    }
}
