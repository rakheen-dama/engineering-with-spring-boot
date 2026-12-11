package com.engineeringwithspringboot.dynamodb.summaries;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DualWriteTest extends ChatLogContractTest {

    @Override
    protected String strategy() {
        return "dual-write";
    }
}
