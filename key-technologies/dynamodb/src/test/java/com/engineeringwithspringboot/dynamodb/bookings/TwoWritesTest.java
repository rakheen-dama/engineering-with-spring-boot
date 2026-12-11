package com.engineeringwithspringboot.dynamodb.bookings;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class TwoWritesTest extends BookingsContractTest {

    @Override
    protected String strategy() {
        return "two-writes";
    }
}
