package com.engineeringwithspringboot.scalingwrites.hotkey;

import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import org.junit.jupiter.api.Tag;

/** Episode 8: keyed by post, the viral post's likes all queue on one partition. */
@Tag("known-broken")
class BatchLogHotKeyTest extends HotKeyContractTest {

    @Override
    protected String strategyKey() {
        return "batch-log";
    }

    @Override
    protected String topic() {
        return Topics.BATCH_LOG;
    }
}
