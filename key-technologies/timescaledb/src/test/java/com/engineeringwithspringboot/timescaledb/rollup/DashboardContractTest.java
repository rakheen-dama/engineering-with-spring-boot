package com.engineeringwithspringboot.timescaledb.rollup;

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

/** Episode 5: the hourly chart is the raw average, and costs a row per point, not a row per sample. */
@TimescaleIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class DashboardContractTest {

    static final Duration EVERY = Duration.ofSeconds(10);
    static final int HOSTS = 8;
    static final int DAYS = 3;
    static final java.time.OffsetDateTime FROM = Fleet.START;
    static final java.time.OffsetDateTime TO = Fleet.START.plusDays(DAYS);

    @Autowired Map<String, Dashboard> strategies;
    @Autowired DashboardController controller;
    @Autowired Explain explain;
    @Autowired Timescale timescale;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    Dashboard dashboard() {
        return strategies.get(strategy());
    }

    /** Read-only tests: load and refresh once. */
    @BeforeAll
    void threeDaysRolledUp() {
        controller.reset();
    }

    @Test
    void everyPointIsTheAverageOfItsRawSamples() {
        var expected = Truth.averages(jdbc, FROM, TO, EVERY, HOSTS, Fleet.Agent.SHEDDING, Duration.ofHours(1));

        Answers.assertSame(Answers.chart(explain, dashboard().hourly(FROM, TO)), expected);
    }

    @Test
    void readsARowPerPointNotARowPerSample() {
        long points = DAYS * 24L * HOSTS;
        var plan = explain.plan(dashboard().hourly(FROM, TO));

        assertThat(plan.rowsRead(timescale.chunks("cpu_dash"))).as("raw samples read, plan: %s", plan).isZero();
        assertThat(plan.scans().stream().mapToLong(s -> Math.round((s.rows() + s.removedByFilter()) * s.loops())).sum())
                .as("rows read in all, for %d points, plan: %s", points, plan).isLessThanOrEqualTo(points);
    }
}
