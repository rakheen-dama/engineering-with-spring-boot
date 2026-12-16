package com.engineeringwithspringboot.newsaggregator.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Every instance reads from the primary: all the reads on one process however many instances are added, and no
 * feed while the primary is down, though two replicas hold a copy.
 */
@Tag("known-broken")
class PrimaryReadsTest extends RedisReadsContract {

    @Override
    protected String reads() {
        return "primary";
    }
}
