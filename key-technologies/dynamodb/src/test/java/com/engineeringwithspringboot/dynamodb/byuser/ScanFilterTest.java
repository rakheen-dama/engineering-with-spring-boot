package com.engineeringwithspringboot.dynamodb.byuser;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ScanFilterTest extends SentMessagesContractTest {

    @Override
    protected String strategy() {
        return "scan-filter";
    }
}
