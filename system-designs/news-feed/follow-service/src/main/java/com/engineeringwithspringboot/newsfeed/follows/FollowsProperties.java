package com.engineeringwithspringboot.newsfeed.follows;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("follows")
public record FollowsProperties(Flag flag, int celebrityThreshold, Duration celebrityRefresh, String followsQueue,
                                Duration relayInterval) {

    /** Episode 7b: where it is written down that an account's posts are fetched on read instead of copied to feeds. */
    public enum Flag { ON_FOLLOW, ON_ACCOUNT }
}
