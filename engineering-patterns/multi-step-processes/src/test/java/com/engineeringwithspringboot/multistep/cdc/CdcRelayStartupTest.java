package com.engineeringwithspringboot.multistep.cdc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.multistep.MultiStepIntegrationTest;
import com.engineeringwithspringboot.multistep.choreography.OrderEvents;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;

/**
 * Episode 11: a relay that can't stream must stop the app from starting, quickly and
 * with the reason. A relay that hangs or dies quietly lets orders stall while the
 * WAL piles up behind its slot.
 */
@MultiStepIntegrationTest
class CdcRelayStartupTest {

    @Autowired
    JdbcConnectionDetails database;

    @Autowired
    OrderEvents events;

    @Test
    void aRelayThatCannotConnectFailsFastWithTheReason() {
        var wrongPassword = new JdbcConnectionDetails() {
            @Override public String getJdbcUrl() { return database.getJdbcUrl(); }
            @Override public String getUsername() { return database.getUsername(); }
            @Override public String getPassword() { return "not-the-password"; }
        };
        var relay = new CdcRelay(wrongPassword, events, true, Duration.ofSeconds(10), "failfast");

        long started = System.nanoTime();
        assertThatThrownBy(relay::start)
                .isInstanceOf(IllegalStateException.class)
                .hasStackTraceContaining("password authentication failed");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20));
        assertThat(relay.isRunning()).as("a relay that failed to start").isFalse();
    }
}
