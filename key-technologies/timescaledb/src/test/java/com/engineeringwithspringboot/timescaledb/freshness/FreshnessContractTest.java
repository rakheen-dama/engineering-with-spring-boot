package com.engineeringwithspringboot.timescaledb.freshness;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import com.engineeringwithspringboot.timescaledb.support.Answers;
import com.engineeringwithspringboot.timescaledb.support.Truth;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 6: two hours are rolled up, then ten more minutes arrive and no refresh has run yet. The chart of the last
 * forty minutes must show all forty, and read raw only the ten that are not rolled up.
 */
@TimescaleIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class FreshnessContractTest {

    static final int NEW_MINUTES = 10;
    static final java.time.OffsetDateTime FROM = Fleet.START.plusMinutes(90);
    static final java.time.OffsetDateTime TO = Fleet.START.plusMinutes(120 + NEW_MINUTES);

    @Autowired Map<String, LiveDashboard> strategies;
    @Autowired LiveController controller;
    @Autowired Explain explain;
    @Autowired Timescale timescale;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    LiveDashboard dashboard() {
        return strategies.get(strategy());
    }

    @BeforeAll
    void twoHoursRolledUpThenTenMinutesMore() {
        controller.reset();
        controller.arrive(NEW_MINUTES);
    }

    @Test
    void theNewestMinutesAreOnTheChart() {
        var expected = Truth.averages(jdbc, FROM, TO, LiveController.EVERY, LiveController.HOSTS, Fleet.Agent.STEADY,
                Duration.ofMinutes(1));

        Answers.assertSame(Answers.chart(explain, dashboard().perMinute(FROM, TO)), expected);
    }

    @Test
    void onlyTheMinutesNotRolledUpAreReadRaw() {
        long tail = NEW_MINUTES * 6L * LiveController.HOSTS;
        var plan = explain.plan(dashboard().perMinute(FROM, TO));

        assertThat(plan.rowsRead(timescale.chunks("cpu_live"))).as("raw samples read, plan: %s", plan)
                .isLessThanOrEqualTo(tail);
    }
}
