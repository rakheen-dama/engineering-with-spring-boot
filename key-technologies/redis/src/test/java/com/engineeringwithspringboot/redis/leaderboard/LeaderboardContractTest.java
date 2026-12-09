package com.engineeringwithspringboot.redis.leaderboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.redis.RedisInfo;
import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
public abstract class LeaderboardContractTest {

    static final int PLAYERS = 10_000;
    static final int K = 10;
    static final long MAX_BYTES_PER_READ = 2_048;

    @Autowired Map<String, Leaderboard> strategies;
    @Autowired RedisCommands<String, String> redis;

    protected abstract String strategy();

    Leaderboard board() {
        return strategies.get(strategy());
    }

    static String player(int i) {
        return "player-%05d".formatted(i);
    }

    @BeforeEach
    void players() {
        redis.flushall();
        for (int i = 0; i < PLAYERS; i++) board().addPoints(player(i), i + 1);
    }

    @Test
    void theTopKIsRightAndCostsKNotN() {
        var top = new AtomicReference<List<Score>>();
        long bytes = bytesRedisSends(() -> top.set(board().top(K)));

        assertThat(top.get()).extracting(Score::player)
                .containsExactlyElementsOf(IntStream.range(0, K).mapToObj(i -> player(PLAYERS - 1 - i)).toList());
        assertThat(bytes)
                .as("bytes Redis sent for one top-%d read of %d players (INFO stats total_net_output_bytes)", K, PLAYERS)
                .isLessThan(MAX_BYTES_PER_READ);
    }

    /** The change in total_net_output_bytes across the call, less what one INFO reply itself adds. */
    long bytesRedisSends(Runnable read) {
        long a = sent(), b = sent();
        long before = sent();
        read.run();
        long after = sent();
        return (after - before) - (b - a);
    }

    long sent() {
        return RedisInfo.read(redis, "stats").number("total_net_output_bytes");
    }
}
