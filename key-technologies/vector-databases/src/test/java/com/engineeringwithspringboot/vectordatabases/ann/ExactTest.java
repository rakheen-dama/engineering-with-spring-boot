package com.engineeringwithspringboot.vectordatabases.ann;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ExactTest extends AnnContractTest {

    @Override
    protected String strategy() {
        return "exact";
    }
}
