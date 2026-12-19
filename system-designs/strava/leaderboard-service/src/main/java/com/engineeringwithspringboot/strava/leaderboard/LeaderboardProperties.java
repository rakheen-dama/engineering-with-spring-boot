package com.engineeringwithspringboot.strava.leaderboard;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("leaderboard")
public record LeaderboardProperties(Read read, Apply apply, Window window, Duration unionTtl, Topics topics,
                                    Redis redis) {

    /** Episode 11: where the all-time board is read from. */
    public enum Read { QUERY, NIGHTLY, SORTED_SET }

    /** Episode 11b: how an event changes the boards. */
    public enum Apply { INCREMENT, RECOMPUTE }

    /** Episode 12: how "the last 7 days" is computed. */
    public enum Window { ACTIVITY_SCAN, DAY_BUCKETS }

    public record Topics(String activities, int partitions) {
    }

    public record Redis(URI uri, String username, String password, String prefix, Duration timeout) {
    }
}
