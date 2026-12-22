package com.engineeringwithspringboot.showcase.strava.leaderboard;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code leaderboard.*} part of leaderboard-service.yaml, which says what each is for. */
@ConfigurationProperties("leaderboard")
public record LeaderboardProperties(Duration mergedFor, Duration rebuildCheckEvery, Topics topics, Redis redis) {

    public record Topics(String activities, boolean create, int partitions, int replicas) {
    }

    public record Redis(String host, int port, boolean tls, String username, String password, Duration timeout, Duration reconnectEvery) {

        @Override
        public String toString() {
            return "Redis[" + username + " at " + host + ":" + port + "]";
        }
    }
}
