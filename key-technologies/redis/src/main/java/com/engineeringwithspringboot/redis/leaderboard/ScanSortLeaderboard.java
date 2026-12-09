package com.engineeringwithspringboot.redis.leaderboard;

import io.lettuce.core.api.sync.RedisCommands;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ❌ Points in a hash ({@code HINCRBY}, atomic and correct), ranked in Java: {@code HGETALL} ships every
 * player to the app on every read, then the app sorts them. O(N) bytes over the network for K rows.
 */
@Component("scan-sort")
class ScanSortLeaderboard implements Leaderboard {

    static final String KEY = "leaderboard:hash";

    private final RedisCommands<String, String> redis;

    ScanSortLeaderboard(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    @Override
    public void addPoints(String player, long points) {
        redis.hincrby(KEY, player, points);
    }

    @Override
    public List<Score> top(int k) {
        return redis.hgetall(KEY).entrySet().stream()
                .map(e -> new Score(e.getKey(), Long.parseLong(e.getValue())))
                .sorted(Comparator.comparingLong(Score::points).reversed())
                .limit(k)
                .toList();
    }
}
