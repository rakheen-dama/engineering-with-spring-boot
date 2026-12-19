package com.engineeringwithspringboot.strava.leaderboard.window;

import com.engineeringwithspringboot.strava.leaderboard.board.Boards;
import com.engineeringwithspringboot.strava.leaderboard.board.Entry;
import com.engineeringwithspringboot.strava.leaderboard.effort.Effort;
import io.lettuce.core.Range;
import io.lettuce.core.ZRange;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Episode 12's ❌ option, the source's: activities in a sorted set by time, each with a hash. A reader takes the ids of
 * the window, fetches every activity's hash, and adds them up in the service. Right, and as much work as there were
 * activities, for every reader.
 */
public class ActivityScanWindows implements Windows {

    private final RedisCommands<String, String> redis;
    private final String prefix;

    public ActivityScanWindows(RedisCommands<String, String> redis, String prefix) {
        this.redis = redis;
        this.prefix = prefix;
    }

    @Override
    public void applied(Effort effort) {
        var id = effort.athleteId() + "|" + effort.activityId();
        for (var type : List.of("RUN", "RIDE")) {
            if (effort.counts() && effort.type().equals(type)) {
                redis.hset(prefix + "activity:" + id, Map.of("athlete", effort.athleteId(), "country", effort.country(),
                        "metres", String.valueOf(effort.metres())));
                redis.zadd(prefix + "activities:" + type, effort.endedAt().toEpochMilli(), id);
            } else {
                redis.zrem(prefix + "activities:" + type, id);
            }
        }
    }

    @Override
    public List<Entry> top(String type, String region, LocalDate last, int days, int k) {
        var from = last.minusDays(days - 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        var to = last.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        var totals = new HashMap<String, Long>();
        for (var id : redis.zrange(prefix + "activities:" + type, ZRange.byScore(
                Range.from(Range.Boundary.including(from), Range.Boundary.excluding(to))))) {
            var activity = redis.hgetall(prefix + "activity:" + id);
            if (region.equals(Boards.WORLD) || region.equals(activity.get("country"))) {
                totals.merge(activity.get("athlete"), Long.parseLong(activity.get("metres")), Long::sum);
            }
        }
        return totals.entrySet().stream().map(e -> new Entry(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(Entry::metres).thenComparing(Entry::athleteId).reversed())
                .limit(k).toList();
    }
}
