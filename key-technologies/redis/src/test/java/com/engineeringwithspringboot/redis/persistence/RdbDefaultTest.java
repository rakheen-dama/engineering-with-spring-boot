package com.engineeringwithspringboot.redis.persistence;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RdbDefaultTest extends PersistenceContractTest {

    @Override
    protected String strategy() {
        return "rdb-default";
    }
}
