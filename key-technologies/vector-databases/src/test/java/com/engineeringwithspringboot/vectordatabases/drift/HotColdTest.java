package com.engineeringwithspringboot.vectordatabases.drift;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.db.Explain;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class HotColdTest extends DriftContractTest {

    @Autowired Explain explain;

    /** The cold tier is searched through its IVF index, and the hot tier by a sequential scan of its few rows. */
    @Test
    void readsColdThroughTheIndexAndHotExactly() {
        var q = items("cluster >= " + Ingest.NEW_CLUSTERS_FROM).getFirst();
        var plan = explain.plan(ingest().nearest(q.vector(), K));

        assertThat(plan.indexes()).as("plan %s", plan).containsExactly("points_cold_embedding_ivf");
        assertThat(plan.seqScans("points_hot")).as("plan %s", plan).isTrue();
        assertThat(plan.seqScans("points_cold")).as("plan %s", plan).isFalse();
    }

    @Override
    protected String strategy() {
        return "hot-cold";
    }
}
