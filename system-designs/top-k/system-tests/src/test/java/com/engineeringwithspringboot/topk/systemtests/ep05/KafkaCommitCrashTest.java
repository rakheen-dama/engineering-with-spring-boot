package com.engineeringwithspringboot.topk.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/**
 * ❌ The position is committed to Kafka after the batch's transaction. The crash falls in between: the restarted
 * consumer reads the batch again from the group's last commit and adds its views a second time.
 */
@Tag("known-broken")
class KafkaCommitCrashTest extends CrashContract {

    @Override
    String offsets() {
        return "kafka";
    }
}
