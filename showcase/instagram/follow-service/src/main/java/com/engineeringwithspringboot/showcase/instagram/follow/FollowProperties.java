package com.engineeringwithspringboot.showcase.instagram.follow;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code follow.*} part of follow-service.yaml.
 *
 * @param followsQueue where new follows, and ends of follows, are sent
 * @param popularFrom  an account with this many followers is popular, and stays it: its posts are fetched on read
 * @param demoPeople   puts the demo's accounts in at the start (contracts/README.md, "The people")
 */
@ConfigurationProperties("follow")
public record FollowProperties(String followsQueue, int popularFrom, boolean demoPeople) {
}
