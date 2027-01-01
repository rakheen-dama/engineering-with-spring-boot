package com.engineeringwithspringboot.showcase.topk.toptitles;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code titles.*} part of top-titles.yaml, which says what each is for. */
@ConfigurationProperties("titles")
public record TitlesProperties(String snapshotsTopic, Redis redis) {

    public record Redis(String host, int port, boolean tls, String username, String password, Duration timeout,
                        Duration reconnectEvery) {

        public Redis {
            Secrets.require("TITLES_REDIS_PASSWORD", password);
        }

        @Override
        public String toString() {
            return "Redis[" + username + " at " + host + ":" + port + "]";
        }
    }
}
