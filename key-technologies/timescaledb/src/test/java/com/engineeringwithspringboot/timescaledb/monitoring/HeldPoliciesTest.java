package com.engineeringwithspringboot.timescaledb.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.timescaledb.TimescaleIntegrationTest;
import com.engineeringwithspringboot.timescaledb.db.Jobs;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Under bootRun the capstone's policies run against the wall clock. A replay holds them, so a refresh or retention
 * job can't act on the same tables halfway through it. The policies are registered here only for the test, and
 * removed afterwards: the other tests run with none.
 */
@TimescaleIntegrationTest
class HeldPoliciesTest {

    @Autowired Tiered tiered;
    @Autowired Jobs jobs;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void registerTheTieredPolicies() {
        tiered.policies().forEach(jdbc::execute);
    }

    @AfterEach
    void removeThem() {
        jdbc.execute("SELECT delete_job(job_id) FROM timescaledb_information.jobs WHERE hypertable_name IS NOT NULL");
    }

    @Test
    void everyPolicyOnTheTiersIsUnscheduledWhileHeldAndScheduledAgainAfter() {
        assertThat(scheduled()).hasSize(5).containsOnly(true);

        var during = jobs.held(tiered.tables(), this::scheduled);

        assertThat(during).hasSize(5).containsOnly(false);
        assertThat(scheduled()).hasSize(5).containsOnly(true);
    }

    @Test
    void aFailedReplayStillReschedulesThemAndReportsItsOwnFailure() {
        assertThatThrownBy(() -> jobs.held(tiered.tables(), () -> {
            throw new IllegalStateException("replay failed");
        })).hasMessage("replay failed");

        assertThat(scheduled()).hasSize(5).containsOnly(true);
    }

    private List<Boolean> scheduled() {
        return jdbc.queryForList("""
                SELECT scheduled FROM timescaledb_information.jobs
                WHERE hypertable_name IN ('mon_raw', 'mon_1m', 'mon_1h') ORDER BY job_id
                """, Boolean.class);
    }
}
