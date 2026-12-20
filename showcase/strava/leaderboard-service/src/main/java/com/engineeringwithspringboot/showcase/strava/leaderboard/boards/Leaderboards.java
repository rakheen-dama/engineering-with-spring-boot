package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

import com.engineeringwithspringboot.showcase.strava.leaderboard.LeaderboardProperties;
import com.engineeringwithspringboot.showcase.strava.leaderboard.redis.Redis;
import com.engineeringwithspringboot.showcase.strava.leaderboard.redis.Script;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Refused;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Refused.Code;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Reads boards: one script each, which also makes sure that they are whole (contracts/redis.md). */
@Component
class Leaderboards {

    private static final Script READ = Script.named("board-read");
    private static final Script READ_MERGED = Script.named("board-read-merged");

    private final Redis redis;
    private final String mergedFor;                        // ms

    Leaderboards(Redis redis, LeaderboardProperties properties) {
        this.redis = redis;
        this.mergedFor = Long.toString(properties.mergedFor().toMillis());
    }

    Leaderboard read(ActivityType type, String region, Window window, int limit, String athlete) {
        return window.days() > 1 ? merged(type, region, window, limit, athlete) : direct(type, region, window, limit, athlete);
    }

    private Leaderboard direct(ActivityType type, String region, Window window, int limit, String athlete) {
        var board = new Board(type.name(), region, window == Window.DAY ? Board.today() : null);
        var answer = whole(redis.run(READ, List.of(BoardWriter.BUILT, board.key()), List.of(Integer.toString(limit), athlete)));
        return new Leaderboard(type, region, window.key(), entries(answer.subList(3, answer.size())), me(answer, athlete),
                List.of(new Fact("board-direct", "board read as it stands, kept up with every event")));
    }

    private Leaderboard merged(ActivityType type, String region, Window window, int limit, String athlete) {
        var today = Board.today();
        var keys = new ArrayList<>(List.of(BoardWriter.BUILT,
                "board:merged:" + type + ":" + region + ":" + today + ":" + window.days()));
        for (int i = 0; i < window.days(); i++) {
            keys.add(new Board(type.name(), region, today.minusDays(i)).key());
        }
        var answer = whole(redis.run(READ_MERGED, keys, List.of(Integer.toString(limit), athlete, mergedFor)));
        return new Leaderboard(type, region, window.key(), entries(answer.subList(4, answer.size())), me(answer, athlete),
                List.of(new Fact("board-merged", "board merged from " + window.days() + " days, "
                        + Long.parseLong(answer.get(3)) / 1_000 + " s ago")));
    }

    private static List<String> whole(List<String> answer) {
        if (answer.getFirst().equals("being-rebuilt")) {
            throw new Refused(Code.BEING_REBUILT);
        }
        return answer;
    }

    private static Leaderboard.Entry me(List<String> answer, String athlete) {
        return answer.get(1).isEmpty() ? null
                : new Leaderboard.Entry(Long.parseLong(answer.get(1)) + 1, athlete, metres(answer.get(2)));
    }

    private static List<Leaderboard.Entry> entries(List<String> places) {
        var entries = new ArrayList<Leaderboard.Entry>();
        for (int i = 0; i < places.size(); i += 2) {
            entries.add(new Leaderboard.Entry(i / 2 + 1, places.get(i), metres(places.get(i + 1))));
        }
        return entries;
    }

    private static long metres(String score) {
        return (long) Double.parseDouble(score);
    }
}
