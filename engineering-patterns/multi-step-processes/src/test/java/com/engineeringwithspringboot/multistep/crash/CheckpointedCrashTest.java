package com.engineeringwithspringboot.multistep.crash;

/** Episode 2: checkpoints plus the recovery poller finish an order after a crash between steps. */
class CheckpointedCrashTest extends CrashContractTest {

    @Override
    protected String strategy() {
        return "checkpointed";
    }
}
