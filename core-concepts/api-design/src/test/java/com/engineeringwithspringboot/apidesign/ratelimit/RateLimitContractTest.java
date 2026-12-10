package com.engineeringwithspringboot.apidesign.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.Api;
import com.engineeringwithspringboot.apidesign.support.Tokens;
import java.util.ArrayList;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 9: limits are per caller. Every test client connects from 127.0.0.1, like colleagues behind one office
 * NAT. 20 requests a minute each, 3 bookings a minute each. Well-behaved callers never see a 429 (bound: 0);
 * a noisy one is cut off at its own limit, with {@code Retry-After}, and nobody else is.
 */
@ApiDesignTest
public abstract class RateLimitContractTest {

    @Autowired Api api;
    @Autowired Tokens tokens;
    @Autowired RateLimits buckets;
    @Autowired RateLimitProperties limits;

    protected abstract String limiter();

    @BeforeEach
    void fullBuckets() {
        buckets.clear();
    }

    Api.Response myBookings(String user) {
        return api.get("/bookings?limiter=" + limiter(), tokens.bearer(user));
    }

    @Test
    void twentyColleaguesBehindOneAddressEachGetTheirOwnBudget() {
        var users = IntStream.rangeClosed(1, 20).mapToObj(i -> "c%02d".formatted(i)).toList();
        users.forEach(tokens::of);
        long refused = 0;
        for (int round = 0; round < 5; round++) {
            for (var user : users) if (myBookings(user).status() == 429) refused++;
        }

        assertThat(refused).as("429s for 20 callers making 5 requests each (limit %d each)", limits.perMinute()).isZero();
    }

    @Test
    void aNoisyCallerIsCutOffAndNobodyElseIs() {
        tokens.of("bob");
        var statuses = new ArrayList<Integer>();
        var retryAfter = new ArrayList<String>();
        for (int i = 0; i < 30; i++) {
            var reply = myBookings("alice");
            statuses.add(reply.status());
            if (reply.status() == 429) retryAfter.add(reply.header("Retry-After"));
        }
        var bob = myBookings("bob");

        assertThat(bob.status()).as("bob's first request after alice's 30").isEqualTo(200);
        assertThat(statuses.stream().filter(s -> s == 200).count()).as("alice's 200s").isEqualTo(limits.perMinute());
        assertThat(retryAfter).as("every 429 says when to retry").hasSize(30 - (int) limits.perMinute())
                .allSatisfy(seconds -> assertThat(Long.parseLong(seconds)).isPositive());
    }

    @Test
    void creatingBookingsHasATighterBudgetOfItsOwn() {
        var statuses = new ArrayList<Integer>();
        for (int i = 0; i < 5; i++) {
            statuses.add(api.post("/events/5/bookings?limiter=" + limiter(), "{\"section\":\"Balcony\",\"quantity\":1}",
                    "Authorization", "Bearer " + tokens.of("bob"), "Idempotency-Key", UUID.randomUUID().toString()).status());
        }

        assertThat(statuses).as("5 bookings in a row (limit %d a minute)", limits.bookingsPerMinute())
                .containsExactly(201, 201, 201, 429, 429);
        assertThat(myBookings("bob").status()).as("reading still works").isEqualTo(200);
    }
}
