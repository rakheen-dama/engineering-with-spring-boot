package com.engineeringwithspringboot.timescaledb;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@TimescaleIntegrationTest
class TimescaledbApplicationTests {

    @Autowired JdbcClient jdbc;

    @Test
    void connectsToTheSameVersionsAsCompose() {
        assertThat(jdbc.sql("SHOW server_version").query(String.class).single()).startsWith("18.");
        assertThat(jdbc.sql("SELECT extversion FROM pg_extension WHERE extname = 'timescaledb'")
                .query(String.class).single()).isEqualTo("2.32.2");
        // The Community Edition: columnstore and continuous aggregates need it, the Apache-2 build lacks them.
        assertThat(jdbc.sql("SHOW timescaledb.license").query(String.class).single()).isEqualTo("timescale");
        assertThat(jdbc.sql("SHOW timescaledb.telemetry_level").query(String.class).single()).isEqualTo("off");
        // Episode 7 counts WAL bytes; nothing but the test may write any.
        assertThat(jdbc.sql("SHOW autovacuum").query(String.class).single()).isEqualTo("off");
        // The image's postgresql.conf must still load the extension when a command line is given.
        assertThat(jdbc.sql("SHOW shared_preload_libraries").query(String.class).single()).contains("timescaledb");
    }

    /**
     * 2.32 adds a columnstore policy to every hypertable with the columnstore on. Against the wall clock it would
     * convert the tests' fixed January days in mid-test, so the migrations remove it, and the capstone's own
     * policies are off here.
     */
    @Test
    void noPolicyJobRunsAgainstTheTestData() {
        assertThat(jdbc.sql("SELECT count(*) FROM timescaledb_information.jobs WHERE hypertable_name IS NOT NULL")
                .query(Long.class).single()).isZero();
    }
}
