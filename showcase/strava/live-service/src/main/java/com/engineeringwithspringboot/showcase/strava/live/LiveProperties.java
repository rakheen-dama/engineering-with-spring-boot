package com.engineeringwithspringboot.showcase.strava.live;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code live.*} part of live-service.yaml, which says what each is for. */
@ConfigurationProperties("live")
public record LiveProperties(Duration sessionTtl, Duration finishedTtl, Duration copyCheckEvery, Topics topics, Redis redis) {

    public record Topics(String friendships, boolean create, int replicas) {
    }

    public record Redis(String host, int port, boolean tls, String username, String password, Duration timeout, Duration reconnectEvery) {

        @Override
        public String toString() {
            return "Redis[" + username + " at " + host + ":" + port + "]";
        }
    }
}
