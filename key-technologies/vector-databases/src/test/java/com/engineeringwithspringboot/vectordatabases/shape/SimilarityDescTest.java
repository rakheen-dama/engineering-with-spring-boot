package com.engineeringwithspringboot.vectordatabases.shape;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SimilarityDescTest extends ShapeContractTest {

    @Override
    protected String strategy() {
        return "similarity-desc";
    }
}
