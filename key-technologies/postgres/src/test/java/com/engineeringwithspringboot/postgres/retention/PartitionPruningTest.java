package com.engineeringwithspringboot.postgres.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.db.Explain;
import com.engineeringwithspringboot.postgres.db.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 8: the planner skips partitions whose range cannot match, but only if the query filters on the key. */
@PostgresIntegrationTest
class PartitionPruningTest {

    @Autowired Explain explain;
    @Autowired EventsData data;

    @BeforeEach
    void sixMonths() {
        data.reset();
    }

    @Test
    void aQueryOnTheRecentMonthReadsOnlyItsPartition() {
        var plan = explain.plan(Query.of("SELECT count(*) FROM events_partitioned WHERE created_at >= '2026-06-01 00:00+00'"));

        assertThat(plan.relations()).as("plan: %s", plan).containsExactly("events_2026_06");
    }

    @Test
    void aQueryWithoutThePartitionKeyReadsEveryPartition() {
        var plan = explain.plan(Query.of("SELECT count(*) FROM events_partitioned WHERE payload LIKE '%user=42 %'"));

        assertThat(plan.relations()).as("plan: %s", plan).hasSize(EventsData.MONTHS);
    }
}
