package com.engineeringwithspringboot.timescaledb.freshness;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 6's demo: each POST /live/samples brings the next minutes, never the same ones twice. */
@TimescaleIntegrationTest
class ArrivingSamplesTest {

    record Span(long samples, long distinctSamples, OffsetDateTime newest) {
    }

    @Autowired LiveController controller;
    @Autowired JdbcClient jdbc;

    @Test
    void eachArrivalFollowsTheNewestSample() {
        controller.reset();
        controller.arrive(10);
        controller.arrive(10);

        var span = jdbc.sql("""
                        SELECT count(*) AS samples, count(DISTINCT (time, host)) AS distinct_samples, max(time) AS newest
                        FROM cpu_live
                        """)
                .query(Span.class).single();

        assertThat(span.samples()).as("samples, %s", span).isEqualTo(span.distinctSamples());
        // Two hours loaded, then twice ten minutes: the newest sample is 10 s before 02:20.
        assertThat(span.newest().toInstant()).isEqualTo(Fleet.START.plusMinutes(140).minusSeconds(10).toInstant());
    }
}
