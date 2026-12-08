package com.engineeringwithspringboot.elasticsearch.concurrency;

class SeqNoConditionalPutTest extends StockContractTest {

    @Override
    protected String strategy() {
        return "seq-no";
    }
}
