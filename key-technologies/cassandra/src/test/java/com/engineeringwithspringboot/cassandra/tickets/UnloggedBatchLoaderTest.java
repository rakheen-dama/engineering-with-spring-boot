package com.engineeringwithspringboot.cassandra.tickets;

import org.junit.jupiter.api.Tag;

/** Episode 8b ❌: each batch spans ~40 partitions through one coordinator; Cassandra warns, rows hop twice. */
@Tag("known-broken")
class UnloggedBatchLoaderTest extends TicketLoaderContractTest {

    @Override
    protected String strategy() {
        return "unlogged-batch";
    }
}
