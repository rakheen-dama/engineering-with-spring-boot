package com.engineeringwithspringboot.cassandra.authors;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class AllowFilteringTest extends AuthorHistoryContractTest {

    @Override
    protected String strategy() {
        return "allow-filtering";
    }
}
