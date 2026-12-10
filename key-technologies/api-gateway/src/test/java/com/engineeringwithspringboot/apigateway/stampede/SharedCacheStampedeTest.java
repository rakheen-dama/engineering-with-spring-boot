package com.engineeringwithspringboot.apigateway.stampede;

import org.junit.jupiter.api.Tag;

/** Episode 9's fix, under episode 10's burst: shared, but every reader that misses goes to the catalog. */
@Tag("known-broken")
class SharedCacheStampedeTest extends StampedeContractTest {

    @Override
    protected String strategy() {
        return "shared-cache";
    }
}
