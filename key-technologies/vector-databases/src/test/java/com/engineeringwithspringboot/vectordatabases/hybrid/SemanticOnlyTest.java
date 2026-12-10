package com.engineeringwithspringboot.vectordatabases.hybrid;

import org.junit.jupiter.api.Tag;

/** Episode 1's semantic search, alone: an embedding of "KV-3817" lands nowhere in particular. */
@Tag("known-broken")
class SemanticOnlyTest extends HybridContractTest {

    @Override
    protected String strategy() {
        return "semantic";
    }
}
