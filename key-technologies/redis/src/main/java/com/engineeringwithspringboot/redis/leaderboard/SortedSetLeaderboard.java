package com.engineeringwithspringboot.redis.leaderboard;

import io.lettuce.core.ZRange;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ✅ A sorted set keeps members ordered by score as they are written: {@code ZINCRBY} is O(log N), and
 * {@code ZRANGE 0 K-1 REV WITHSCORES} returns just the top K, O(log N + K). Redis does the ranking.
 */
@Component("zset")
class SortedSetLeaderboard implements Leaderboard {

    static final String KEY = "leaderboard:zset";

    private final RedisCommands<String, String> redis;

    SortedSetLeaderboard(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    @Override
    public void addPoints(String player, long points) {
        redis.zincrby(KEY, points, player);
    }

    @Override
    public List<Score> top(int k) {
        return redis.zrangeWithScores(KEY, ZRange.byIndex(0, k - 1).rev()).stream()
                .map(s -> new Score(s.getValue(), (long) s.getScore()))
                .toList();
    }
}
