package com.engineeringwithspringboot.apidesign.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.Api;
import com.engineeringwithspringboot.apidesign.support.StallingObserver;
import com.engineeringwithspringboot.apidesign.support.Tokens;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 5: retrying a booking is safe. However many times one logical booking (one {@code Idempotency-Key})
 * arrives, after a lost reply or as concurrent copies, exactly one booking exists and every copy gets the same
 * reply. Reusing a key for a different booking creates nothing.
 */
@ApiDesignTest
public abstract class RetryContractTest {

    static final long EVENT = 3;
    static final String TWO_GA = "{\"section\":\"GA\",\"quantity\":2}";

    @Autowired Api api;
    @Autowired Tokens tokens;
    @Autowired JdbcClient jdbc;
    @Autowired StallingObserver observer;

    protected abstract String strategy();

    long before;

    @BeforeEach
    void rememberTheLastBooking() {
        before = jdbc.sql("SELECT coalesce(max(id), 0) FROM bookings").query(Long.class).single();
    }

    long bookingsMade() {
        return jdbc.sql("SELECT count(*) FROM bookings WHERE id > ? AND event_id = ?").params(before, EVENT)
                .query(Long.class).single();
    }

    Api.Response book(String key, String body, Duration timeout) {
        return api.send("POST", "/events/%d/bookings?strategy=%s".formatted(EVENT, strategy()), body, timeout,
                "Authorization", "Bearer " + tokens.of("alice"), "Idempotency-Key", key);
    }

    @Test
    void retriesAfterALostReplyBookOnce() {
        var key = UUID.randomUUID().toString();
        var release = observer.holdNextReply();

        assertThatThrownBy(() -> book(key, TWO_GA, Duration.ofSeconds(1)))
                .hasRootCauseInstanceOf(HttpTimeoutException.class);
        release.countDown();
        var retries = new ArrayList<Api.Response>();
        for (int i = 0; i < 3; i++) retries.add(book(key, TWO_GA, Duration.ofSeconds(10)));

        assertThat(bookingsMade()).as("bookings after 1 timed-out request and 3 retries").isEqualTo(1);
        assertThat(retries).allSatisfy(r -> assertThat(r.status()).as(r.text()).isEqualTo(201));
        assertThat(retries).extracting(Api.Response::text).as("every retry gets the same reply").containsOnly(retries.getFirst().text());
    }

    @Test
    void concurrentCopiesBookOnce() throws Exception {
        var key = UUID.randomUUID().toString();
        tokens.of("alice");
        var start = new CountDownLatch(1);
        var replies = new ArrayList<Future<Api.Response>>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 3; i++) {
                replies.add(threads.submit(() -> {
                    start.await();
                    return book(key, TWO_GA, Duration.ofSeconds(10));
                }));
            }
            start.countDown();
        }
        List<String> bodies = new ArrayList<>();
        for (var reply : replies) bodies.add(reply.get().status() + " " + reply.get().text());

        assertThat(bookingsMade()).as("bookings after 3 concurrent copies").isEqualTo(1);
        assertThat(bodies).as("every copy gets the same reply").containsOnly(bodies.getFirst());
        assertThat(bodies.getFirst()).startsWith("201 ");
    }

    @Test
    void aKeyReusedForADifferentBookingBooksNothingMore() {
        var key = UUID.randomUUID().toString();
        assertThat(book(key, TWO_GA, Duration.ofSeconds(10)).status()).isEqualTo(201);

        var reused = book(key, "{\"section\":\"VIP\",\"quantity\":4}", Duration.ofSeconds(10));

        assertThat(bookingsMade()).as("bookings after reusing a key for another booking").isEqualTo(1);
        assertThat(reused.status()).as(reused.text()).isEqualTo(422);
        assertThat(reused.json().get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }
}
