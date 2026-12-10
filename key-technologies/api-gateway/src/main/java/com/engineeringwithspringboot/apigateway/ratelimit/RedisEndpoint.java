package com.engineeringwithspringboot.apigateway.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param uri the Redis every gateway instance shares, e.g. {@code redis://localhost:6384} */
@ConfigurationProperties("ewsb.redis")
public record RedisEndpoint(String uri) {
}
