package com.engineeringwithspringboot.cassandra.authors;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ByAuthorTest extends AuthorHistoryContractTest {

    @Override
    protected String strategy() {
        return "by-author";
    }

    /** The page is one partition: no range requests, and each replica asked reads exactly the page. */
    @Test
    void readsOnePartitionAndOnlyThePage() {
        var trace = postThenAsk().trace();
        assertThat(trace.mentions("Submitting range requests")).as("range reads. %s", trace).isFalse();
        assertThat(trace.mostLiveRowsByOneReplica()).as("rows read by any one replica. %s", trace).isEqualTo(PAGE);
    }
}
