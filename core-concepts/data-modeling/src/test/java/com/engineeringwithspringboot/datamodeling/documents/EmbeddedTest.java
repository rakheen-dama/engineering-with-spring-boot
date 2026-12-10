package com.engineeringwithspringboot.datamodeling.documents;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class EmbeddedTest extends ReviewWriteContractTest {

    @Override
    protected String strategy() {
        return "embedded";
    }
}
