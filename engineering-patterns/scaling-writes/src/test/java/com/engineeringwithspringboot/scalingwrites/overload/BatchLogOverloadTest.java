package com.engineeringwithspringboot.scalingwrites.overload;

import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import org.junit.jupiter.api.Tag;

/** Episode 5: the queue accepts everything, so under sustained overload the backlog only grows. */
@Tag("known-broken")
class BatchLogOverloadTest extends OverloadContractTest {

    @Override
    protected String strategyKey() {
        return "batch-log";
    }

    @Override
    protected String topic() {
        return Topics.BATCH_LOG;
    }
}
