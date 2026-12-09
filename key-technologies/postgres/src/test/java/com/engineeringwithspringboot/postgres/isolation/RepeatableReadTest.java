package com.engineeringwithspringboot.postgres.isolation;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RepeatableReadTest extends IsolationContractTest {

    @Override
    protected String strategy() {
        return "repeatable-read";
    }
}
