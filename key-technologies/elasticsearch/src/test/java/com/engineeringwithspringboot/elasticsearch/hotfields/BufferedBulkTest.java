package com.engineeringwithspringboot.elasticsearch.hotfields;

class BufferedBulkTest extends LikeCounterContractTest {

    @Override
    protected String strategy() {
        return "buffered-bulk";
    }
}
