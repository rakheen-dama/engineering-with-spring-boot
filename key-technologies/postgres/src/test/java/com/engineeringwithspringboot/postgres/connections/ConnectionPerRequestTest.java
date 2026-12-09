package com.engineeringwithspringboot.postgres.connections;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ConnectionPerRequestTest extends ConnectionsContractTest {

    @Override
    protected String strategy() {
        return "connection-per-request";
    }
}
