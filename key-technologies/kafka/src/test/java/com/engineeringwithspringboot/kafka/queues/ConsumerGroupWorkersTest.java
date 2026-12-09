package com.engineeringwithspringboot.kafka.queues;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ConsumerGroupWorkersTest extends QueueContractTest {

    @Override
    protected String strategy() {
        return "consumer-group";
    }
}
