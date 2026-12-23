package com.engineeringwithspringboot.topk.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.FailSend;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.Workload;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Episode 11: a player resends a request when it got no 202: after a 503 (some of its views may have reached Kafka
 * before a send failed), or after a timeout (all of them may have been counted, the answer lost). With exact counts,
 * a resend must count once. A request with a new key is new views, and counts again; so is a key sent again with
 * other views.
 */
abstract class ResendContract extends SystemTest {

    private final FailSend failSend = new FailSend();

    /** ingest.requests */
    abstract String requests();

    /** counter.dedupe */
    abstract String dedupe();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.shards(2)
                .set(Service.INGEST, "ingest.requests", requests())
                .set(Service.COUNTER, "counter.dedupe", dedupe())
                .set(Service.TOPK, "topk.reads", "on-demand")
                .bean(Service.INGEST, failSend);
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T10:10:00Z");
    }

    /** On a slow broker the first request can still get a 503; the tests count on their first 202, so this one is sent before. */
    @BeforeAll
    void startTheProducer() {
        send(views("v-first", 1, at("09:05")));
    }

    @Test
    void aResendCountsOnceAndANewRequestCountsAgain() {
        // A lost acknowledgement: the request went through, the player never saw the 202, and sends it again.
        // The resend comes after the first copy has been counted and flushed: the key is remembered across flushes,
        // not only within one.
        var first = Workload.zipf("v", 20, 200, 1.1, 11, at("09:10"), Duration.ofMinutes(10));
        assertThat(api.send(first, "request-1")).isEqualTo(202);
        truth.add(first);
        counter.awaitApplied();
        assertThat(api.send(first, "request-1")).as("the resend").isEqualTo(202);
        counter.awaitApplied();
        assertExact("after a resend in a later flush");

        // A send fails partway: 503. Some views may be on their way already; the player sends them all again.
        var second = Workload.zipf("v", 20, 200, 1.1, 12, at("09:30"), Duration.ofMinutes(10));
        failSend.armAt(100);
        assertThat(api.send(second, "request-2")).as("the request that fails partway").isEqualTo(503);
        assertThat(api.send(second, "request-2")).as("the resend").isEqualTo(202);
        truth.add(second);

        // The same views again under a new key: a new request, counted again.
        assertThat(api.send(first, "request-3")).isEqualTo(202);
        truth.add(first);

        // A key used again with other views (another player's, or a careless one's): not a resend. Counted, not
        // silently dropped; the key is scoped to the views it was sent with.
        var other = Workload.zipf("v", 20, 100, 1.1, 13, at("09:50"), Duration.ofMinutes(5));
        assertThat(api.send(other, "request-1")).isEqualTo(202);
        truth.add(other);

        counter.awaitApplied();
        assertExact("at the end");
    }

    private void assertExact(String when) {
        for (var window : List.of("hour", "all-time")) {
            assertThat(api.top(window, 20)).as("%s, %s", window, when)
                    .isEqualTo(truth.top(window, clock.instant(), 20));
        }
    }

    private static Instant at(String time) {
        return Instant.parse("2026-12-01T" + time + ":00Z");
    }
}
