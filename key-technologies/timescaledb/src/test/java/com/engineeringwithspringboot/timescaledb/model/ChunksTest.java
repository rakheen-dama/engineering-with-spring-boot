package com.engineeringwithspringboot.timescaledb.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Explain;
import com.engineeringwithspringboot.timescaledb.db.Timescale;
import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 1: time partitioning, as TimescaleDB reports it. */
@TimescaleIntegrationTest
class ChunksTest {

    static final int HOSTS = 8;

    @Autowired Fleet fleet;
    @Autowired Timescale timescale;
    @Autowired Explain explain;
    @Autowired Hypertable hypertable;

    @BeforeEach
    void threeDays() {
        fleet.load("cpu", Fleet.START, Fleet.START.plusDays(3), Duration.ofSeconds(10), HOSTS, Fleet.Agent.STEADY);
    }

    @Test
    void oneChunkPerDay() {
        assertThat(timescale.chunks("cpu")).hasSize(3);
    }

    @Test
    void anHourReadsOnlyItsDaysChunkAndOnlyItsSamples() {
        var from = Fleet.START.plusDays(1).plusHours(10);
        var plan = explain.plan(hypertable.hostAverages(from, from.plusHours(1)));

        var chunks = timescale.chunks("cpu");
        var secondDay = chunks.stream().skip(1).findFirst().orElseThrow();
        assertThat(plan.relations()).as("plan: %s", plan).containsExactly(secondDay);
        assertThat(plan.rowsRead(chunks)).as("plan: %s", plan).isEqualTo(HOSTS * 360L);
    }
}
