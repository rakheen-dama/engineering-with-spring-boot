package com.engineeringwithspringboot.cassandra.tickets;

class TokenAwareLoaderTest extends TicketLoaderContractTest {

    @Override
    protected String strategy() {
        return "token-aware";
    }
}
