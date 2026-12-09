package com.engineeringwithspringboot.redis;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where the Redis servers are. Two kinds of server, so no single Spring Boot service connection:
 * one standalone primary (episodes 1-9) and the seed nodes of a Redis Cluster (episode 10).
 */
@ConfigurationProperties("ewsb.redis")
public record RedisEndpoints(String primary, List<String> cluster) {
}
