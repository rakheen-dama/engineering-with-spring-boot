package com.engineeringwithspringboot.postgres.connections;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Every instance's pool connects to Postgres itself. Four pools of ten want 40 processes from a server
 * that allows 30 (and keeps 3 of those for superusers), so some pools never fill: Postgres refuses their
 * connections with 53300, and each new instance makes it worse.
 */
@Tag("known-broken")
class DirectInstancesTest extends InstancesContractTest {

    @Override
    protected String jdbcUrl() {
        return database.getJdbcUrl();
    }
}
