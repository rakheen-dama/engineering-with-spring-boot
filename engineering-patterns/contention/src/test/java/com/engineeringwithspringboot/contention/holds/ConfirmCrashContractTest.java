package com.engineeringwithspringboot.contention.holds;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.contention.ContentionIntegrationTest;
import com.engineeringwithspringboot.contention.seats.SeatedEvents;
import com.engineeringwithspringboot.contention.support.FailureInjector;
import com.engineeringwithspringboot.contention.support.FailurePoint;
import com.engineeringwithspringboot.contention.support.SimulatedCrashException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7's punchline: the process dies halfway through confirming Alice's purchase.
 * Whatever happened, Bob must not be able to grab the seat she was paying for.
 */
@ContentionIntegrationTest
abstract class ConfirmCrashContractTest {

    @Autowired
    Map<String, SeatHoldStrategy> strategies;

    @Autowired
    SeatedEvents seatedEvents;

    @Autowired
    FailureInjector failures;

    protected abstract String strategy();

    @AfterEach
    void disarm() {
        failures.disarm();
    }

    @Test
    void aCrashMidConfirmNeverHandsThePaidSeatToSomeoneElse() {
        var subject = strategies.get(strategy());
        long eventId = seatedEvents.create("crash demo", 1, 1).getId();
        long seatId = seatedEvents.seatId(eventId, "A1");

        assertThat(subject.hold(seatId, "alice", Duration.ofMinutes(10))).isTrue();

        failures.arm(FailurePoint.CONFIRM_BETWEEN_WRITES);
        assertThatThrownBy(() -> subject.confirm(seatId, "alice")).isInstanceOf(SimulatedCrashException.class);

        assertThat(subject.hold(seatId, "bob", Duration.ofMinutes(10)))
                .as("bob grabbed the seat alice was paying for")
                .isFalse();
    }
}
