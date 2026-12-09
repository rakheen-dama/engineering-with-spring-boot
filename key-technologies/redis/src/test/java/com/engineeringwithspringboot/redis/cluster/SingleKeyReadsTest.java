package com.engineeringwithspringboot.redis.cluster;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SingleKeyReadsTest extends HotKeyContractTest {

    @Override
    protected String strategy() {
        return "hot-single";
    }
}
