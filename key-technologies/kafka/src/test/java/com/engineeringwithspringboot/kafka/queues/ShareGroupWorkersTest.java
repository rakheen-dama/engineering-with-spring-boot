package com.engineeringwithspringboot.kafka.queues;

class ShareGroupWorkersTest extends QueueContractTest {

    @Override
    protected String strategy() {
        return "share-group";
    }
}
