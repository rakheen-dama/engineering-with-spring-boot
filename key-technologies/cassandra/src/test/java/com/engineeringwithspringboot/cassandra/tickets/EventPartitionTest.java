package com.engineeringwithspringboot.cassandra.tickets;

import org.junit.jupiter.api.Tag;

/** Episode 8 ❌: the venue map reads every ticket of the event to add them up. */
@Tag("known-broken")
class EventPartitionTest extends TicketBrowsingContractTest {

    @Override
    protected String strategy() {
        return "event-partition";
    }
}
