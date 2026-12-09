package com.engineeringwithspringboot.timescaledb.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import com.engineeringwithspringboot.timescaledb.support.Answers;
import com.engineeringwithspringboot.timescaledb.support.Truth;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 9: a month of 4 hosts every 10 s (backing off under load), with the jobs run at the end of every day.
 * Then the dashboard: every chart is the raw average, and a month's chart reads a row per point.
 */
@TimescaleIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class MonitoringContractTest {

    static final int DAYS = 30;
    static final int HOSTS = MonitoringController.HOSTS;

    @Autowired Map<String, Monitoring> strategies;
    @Autowired MonitoringController controller;
    @Autowired Explain explain;
    @Autowired JdbcClient jdbc;

    OffsetDateTime now;

    protected abstract String strategy();

    Monitoring monitoring() {
        return strategies.get(strategy());
    }

    @BeforeAll
    void aMonthOfSamplesAndJobs() {
        now = controller.replay(strategy(), Fleet.START, DAYS);
    }

    @Test
    void aMonthChartIsTheRawAverageOfEveryHour() {
        var expected = truth(Fleet.START, now, Duration.ofHours(1));

        Answers.assertSame(Answers.chart(explain, monitoring().chart(Fleet.START, now)), expected);
    }

    @Test
    void anHourChartIsTheRawAverageOfEveryMinute() {
        var from = now.minusHours(1);
        var expected = truth(from, now, Duration.ofMinutes(1));

        Answers.assertSame(Answers.chart(explain, monitoring().chart(from, now)), expected);
    }

    @Test
    void aMonthChartReadsARowPerPoint() {
        long points = DAYS * 24L * HOSTS;
        var plan = explain.plan(monitoring().chart(Fleet.START, now));

        long read = plan.scans().stream().mapToLong(s -> Math.round((s.rows() + s.removedByFilter()) * s.loops())).sum();
        assertThat(read).as("rows read for %d points, plan: %s", points, plan).isLessThanOrEqualTo(points);
    }

    private Map<String, Double> truth(OffsetDateTime from, OffsetDateTime to, Duration bucket) {
        return Truth.averages(jdbc, from, to, MonitoringController.EVERY, HOSTS, Fleet.Agent.SHEDDING, bucket);
    }
}
