package com.engineeringwithspringboot.vectordatabases.search;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class KeywordTest extends SearchContractTest {

    @Override
    protected String strategy() {
        return "keyword";
    }
}
