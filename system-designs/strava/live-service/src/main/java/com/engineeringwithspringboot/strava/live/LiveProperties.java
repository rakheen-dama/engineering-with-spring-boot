package com.engineeringwithspringboot.strava.live;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("live")
public record LiveProperties(Poll poll, Duration sessionTtl, Duration finishedTtl, Duration friendsCheck,
                             String group, Topics topics, Redis redis) {

    /** Episode 8: what a friend's poll answers. */
    public enum Poll { FULL_ROUTE, SINCE_CURSOR }

    public record Topics(String friendships) {
    }

    public record Redis(URI uri, String username, String password, String prefix, Duration timeout) {
    }
}
