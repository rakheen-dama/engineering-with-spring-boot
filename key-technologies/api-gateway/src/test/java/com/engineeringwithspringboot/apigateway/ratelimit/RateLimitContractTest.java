package com.engineeringwithspringboot.apigateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apigateway.GatewayClient;
import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import com.engineeringwithspringboot.apigateway.support.Edge;
import com.engineeringwithspringboot.apigateway.support.GatewayFleet;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Episode 5: {@value GatewayFleet#SIZE} gateways behind nginx (round robin), each client limited to
 * {@code ewsb.rate-limit.capacity} requests per period (5 per hour in tests: nothing refills during a
 * test). The proof is how many requests the orders service received.
 */
public abstract class RateLimitContractTest extends GatewayContractTest {

    static RedisClient redisClient;
    static RedisCommands<String, String> redis;

    @Autowired ApplicationContext context;
    @Autowired RateLimitProperties limit;
    @Autowired RedisEndpoint endpoint;

    @BeforeEach
    void emptyRedis() {
        if (redis == null) {
            redisClient = RedisClient.create(endpoint.uri());
            redis = redisClient.connect().sync();
        }
        redis.flushall();
    }

    @AfterAll
    static void closeRedis() {
        if (redisClient != null) redisClient.shutdown();
        redisClient = null;
        redis = null;
    }

    GatewayClient throughLoadBalancer() {
        return new GatewayClient(Edge.loadBalancer(GatewayFleet.ports(context, port)), strategy());
    }

    List<Integer> burst(String apiKey, long requests) {
        var lb = throughLoadBalancer();
        var statuses = new ArrayList<Integer>();
        for (int i = 0; i < requests; i++) statuses.add(lb.get("/orders/42", "X-Api-Key", apiKey).status());
        return statuses;
    }

    static String newClient() {
        return "client-" + UUID.randomUUID();
    }

    @Test
    void aClientGetsItsLimitHoweverManyGatewaysThereAre() {
        var statuses = burst(newClient(), limit.capacity() * GatewayFleet.SIZE);

        assertThat(backend("orders").received())
                .as("requests the orders service received from one client limited to %d (statuses: %s)",
                        limit.capacity(), statuses)
                .hasSize((int) limit.capacity());
        assertThat(statuses).filteredOn(s -> s == 429).hasSize((int) (limit.capacity() * (GatewayFleet.SIZE - 1)));
    }

    @Test
    void oneClientsBurstDoesNotThrottleAnother() {
        burst(newClient(), limit.capacity());

        var other = burst(newClient(), 1);

        assertThat(other).as("a quiet client's first request, after another client used its whole limit")
                .containsExactly(200);
    }
}
