package com.engineeringwithspringboot.vectordatabases.qdrant;

class QdrantPayloadIndexTest extends QdrantContractTest {

    @Override
    protected String strategy() {
        return "qdrant-payload-index";
    }
}
