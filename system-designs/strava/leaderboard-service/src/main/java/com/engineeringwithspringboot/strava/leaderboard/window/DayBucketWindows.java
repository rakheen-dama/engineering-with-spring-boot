package com.engineeringwithspringboot.strava.leaderboard.window;

import com.engineeringwithspringboot.strava.leaderboard.board.Boards;
import com.engineeringwithspringboot.strava.leaderboard.board.Entry;
import com.engineeringwithspringboot.strava.leaderboard.effort.Effort;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.io.ClassPathResource;

/**
 * Episode 12's fix: a board per day, kept like the all-time one. A window is its days' boards merged inside Redis
 * ({@code ZUNIONSTORE} adds up an athlete's scores), and the merged board serves everybody for a few seconds.
 */
public class DayBucketWindows implements Windows {

    private final RedisCommands<String, String> redis;
    private final Boards boards;
    private final String prefix;
    private final Duration ttl;
    private final String unionTop;

    public DayBucketWindows(RedisCommands<String, String> redis, Boards boards, String prefix, Duration ttl) {
        this.redis = redis;
        this.boards = boards;
        this.prefix = prefix;
        this.ttl = ttl;
        try {
            this.unionTop = new ClassPathResource("leaderboard-service/union-top.lua")
                    .getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The day boards are kept by BoardUpdates. */
    @Override
    public void applied(Effort effort) {
    }

    @Override
    public List<Entry> top(String type, String region, LocalDate last, int days, int k) {
        if (days == 1) {
            return boards.top(boards.day(type, region, last), k);
        }
        var keys = new ArrayList<String>();
        keys.add(prefix + "union:" + type + ":" + region + ":" + last + ":" + days);
        for (int i = 0; i < days; i++) {
            keys.add(boards.day(type, region, last.minusDays(i)));
        }
        List<String> flat = redis.eval(unionTop, ScriptOutputType.MULTI, keys.toArray(String[]::new),
                String.valueOf(k), String.valueOf(ttl.toMillis()));
        var top = new ArrayList<Entry>();
        for (int i = 0; i < flat.size(); i += 2) {
            top.add(new Entry(flat.get(i), (long) Double.parseDouble(flat.get(i + 1))));
        }
        return top;
    }
}
