package com.engineeringwithspringboot.cassandra.authors;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SaiTest extends AuthorHistoryContractTest {

    @Override
    protected String strategy() {
        return "sai";
    }

    /**
     * What SAI doesn't change: the query names no partition, so the coordinator still splits the whole ring into
     * range requests. Each replica then reads through its own index instead of every row.
     */
    @Test
    void readsThroughTheIndexButAcrossTheWholeRing() {
        var trace = postThenAsk().trace();
        assertThat(trace.mentions("Submitting range requests on")).as("a range read over the ring. %s", trace).isTrue();
        assertThat(trace.mentions("using index posts_indexed_author")).as("the read used the index. %s", trace).isTrue();
    }
}
