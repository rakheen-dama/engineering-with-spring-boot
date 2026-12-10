package com.engineeringwithspringboot.apigateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RedisPerClientTest extends RateLimitContractTest {

    @Override
    protected String strategy() {
        return "redis-per-client";
    }

    /** What Redis holds: one bucket per client, whichever gateway served it. */
    @Test
    void eachClientHasOneBucketInRedis() {
        var alice = newClient();
        var bob = newClient();
        burst(alice, 4);
        burst(bob, 2);

        assertThat(redis.keys(Clients.PREFIX + "*")).containsExactlyInAnyOrder(Clients.PREFIX + alice, Clients.PREFIX + bob);
    }
}
