package com.engineeringwithspringboot.timescaledb.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import com.engineeringwithspringboot.timescaledb.fleet.Sample;
import com.engineeringwithspringboot.timescaledb.support.Truth;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 1: wherever the samples live, the answers are the fleet's. */
@TimescaleIntegrationTest
public abstract class MetricsContractTest {

    static final Duration EVERY = Duration.ofSeconds(10);
    static final int HOSTS = 8;
    static final int DAYS = 2;

    @Autowired Map<String, Metrics> strategies;
    @Autowired Fleet fleet;
    @Autowired Explain explain;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    Metrics metrics() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void twoDays() {
        fleet.load(metrics().table(), Fleet.START, Fleet.START.plusDays(DAYS), EVERY, HOSTS, Fleet.Agent.STEADY);
    }

    @Test
    void averagesAreWhatTheFleetReported() {
        var from = Fleet.START.plusHours(10);
        var to = Fleet.START.plusHours(16);

        var expected = Truth.averages(jdbc, from, to, EVERY, HOSTS, Fleet.Agent.STEADY, null);
        var actual = averages(from, to);

        assertThat(expected).hasSize(HOSTS);
        assertThat(actual).hasSameSizeAs(expected);
        expected.forEach((host, usage) -> assertThat(actual.get(host)).as(host).isCloseTo(usage, within(1e-9)));
    }

    @Test
    void aWrittenSampleIsReadBack() {
        var minute = Fleet.START.plusDays(DAYS).plusMinutes(5);
        fleet.insert(metrics().table(), List.of(new Sample(minute, "host-99", 40), new Sample(minute.plusSeconds(10), "host-99", 60)));

        assertThat(averages(minute, minute.plusMinutes(1))).containsExactly(Map.entry("host-99", 50.0));
    }

    private Map<String, Double> averages(java.time.OffsetDateTime from, java.time.OffsetDateTime to) {
        var answer = new LinkedHashMap<String, Double>();
        explain.statement(metrics().hostAverages(from, to))
                .query(rs -> {
                    answer.put(rs.getString("host"), rs.getDouble("usage"));
                });
        return answer;
    }
}
