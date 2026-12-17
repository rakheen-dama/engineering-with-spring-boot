package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TimelineTest {

    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");

    private static DeliveryViews.Attempt row(int attempt, Integer status) {
        return new DeliveryViews.Attempt(attempt, NOW, 5, status, status == null ? "timeout" : null, null, null);
    }

    @Test
    void anAttemptWhoseWorkerDiedShowsAsNoResult() {
        // The worker of attempt 1 was killed after sending; attempt 2 delivered it.
        var timeline = Timeline.of(List.of(row(2, 200)), 2, "DELIVERED", null, NOW);

        assertThat(timeline).extracting(Timeline.Entry::attempt, Timeline.Entry::kind).containsExactly(
                org.assertj.core.groups.Tuple.tuple(1, Timeline.Kind.NO_RESULT),
                org.assertj.core.groups.Tuple.tuple(2, Timeline.Kind.RESULT));
    }

    @Test
    void theCurrentAttemptIsInFlightWhileItsLeaseHolds() {
        var timeline = Timeline.of(List.of(row(1, 503)), 2, "IN_FLIGHT", NOW.plusSeconds(20), NOW);

        assertThat(timeline.getLast().kind()).isEqualTo(Timeline.Kind.IN_FLIGHT);
        assertThat(Timeline.of(List.of(row(1, 503)), 2, "IN_FLIGHT", NOW.minusSeconds(1), NOW).getLast().kind())
                .isEqualTo(Timeline.Kind.NO_RESULT);
    }

    @Test
    void aReplayStartsANewRunAtAttemptOne() {
        var dead = List.of(row(1, 500), row(2, 500), row(3, 500));
        var replayed = new java.util.ArrayList<>(dead);
        replayed.add(row(1, 200));

        var timeline = Timeline.of(replayed, 1, "DELIVERED", null, NOW);
        assertThat(timeline).extracting(Timeline.Entry::run).containsExactly(1, 1, 1, 2);
        assertThat(timeline.getLast().result().statusCode()).isEqualTo(200);

        // Replayed and claimed again, before any result of the new run: it is in run 2.
        var inFlight = Timeline.of(dead, 1, "IN_FLIGHT", NOW.plusSeconds(5), NOW);
        assertThat(inFlight.getLast().run()).isEqualTo(2);
        assertThat(inFlight.getLast().kind()).isEqualTo(Timeline.Kind.IN_FLIGHT);
    }
}
