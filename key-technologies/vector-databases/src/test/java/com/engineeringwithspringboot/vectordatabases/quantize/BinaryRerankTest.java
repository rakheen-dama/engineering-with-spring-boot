package com.engineeringwithspringboot.vectordatabases.quantize;

class BinaryRerankTest extends QuantizeContractTest {

    @Override
    protected String strategy() {
        return "binary-rerank";
    }
}
