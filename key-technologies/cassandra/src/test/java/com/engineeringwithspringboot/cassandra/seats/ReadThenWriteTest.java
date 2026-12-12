package com.engineeringwithspringboot.cassandra.seats;

import org.junit.jupiter.api.Tag;

/** Episode 6 ❌: several buyers read "free" before any writes; all are told yes, the row keeps one. */
@Tag("known-broken")
class ReadThenWriteTest extends SeatHoldsContractTest {

    @Override
    protected String strategy() {
        return "read-then-write";
    }
}
