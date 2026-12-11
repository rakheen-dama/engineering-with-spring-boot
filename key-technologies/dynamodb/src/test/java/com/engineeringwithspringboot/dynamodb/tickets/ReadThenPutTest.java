package com.engineeringwithspringboot.dynamodb.tickets;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ReadThenPutTest extends TicketSalesContractTest {

    @Override
    protected String strategy() {
        return "read-then-put";
    }
}
