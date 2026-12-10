package com.engineeringwithspringboot.vectordatabases.qdrant;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class QdrantUnindexedFilterTest extends QdrantContractTest {

    @Override
    protected String strategy() {
        return "qdrant-unindexed-filter";
    }
}
