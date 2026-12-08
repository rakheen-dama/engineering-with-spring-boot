package com.engineeringwithspringboot.elasticsearch.refresh;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RefreshEveryWriteTest extends FreshWritesContractTest {

    @Override
    protected String strategy() {
        return "refresh-every-write";
    }
}
