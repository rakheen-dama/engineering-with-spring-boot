package com.engineeringwithspringboot.temporal.sticky;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class CacheTinyTest extends WorkflowCacheContractTest {

    @Override
    String strategy() {
        return "cache-tiny";
    }
}
