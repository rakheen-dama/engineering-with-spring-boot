package com.engineeringwithspringboot.elasticsearch.concurrency;

class ScriptedUpdateTest extends StockContractTest {

    @Override
    protected String strategy() {
        return "partial-update";
    }
}
