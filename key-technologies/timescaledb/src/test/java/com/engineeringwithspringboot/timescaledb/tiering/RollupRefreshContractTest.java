package com.engineeringwithspringboot.timescaledb.tiering;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Query;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import com.engineeringwithspringboot.timescaledb.support.Answers;
import com.engineeringwithspringboot.timescaledb.support.Truth;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 8: the hourly rollup must outlive the raw samples it was made from, and keep up with new ones. Fourteen
 * days are rolled up, the first week's raw chunks expire, a fifteenth day arrives, and the refresh job runs.
 */
@TimescaleIntegrationTest
public abstract class RollupRefreshContractTest {

    @Autowired Map<String, RollupRefresh> strategies;
    @Autowired TieringController controller;
    @Autowired Timescale timescale;
    @Autowired Explain explain;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    @Test
    void everyHourOfAllFifteenDaysIsStillCharted() {
        controller.run(strategy());

        var from = Fleet.START;
        var to = Fleet.START.plusDays(15);
        assertThat(jdbc.sql("SELECT count(*) FROM cpu_tier WHERE time < ?").param(Fleet.START.plusDays(7))
                .query(Long.class).single()).as("raw samples of the expired week").isZero();

        var expected = Truth.averages(jdbc, from, to, TieringController.EVERY, TieringController.HOSTS,
                Fleet.Agent.STEADY, Duration.ofHours(1));
        var actual = Answers.chart(explain, Query.of("""
                SELECT bucket, host, sum / samples AS usage FROM cpu_tier_1h
                WHERE bucket >= ? AND bucket < ?
                """, from, to));

        Answers.assertSame(actual, expected);
    }
}
