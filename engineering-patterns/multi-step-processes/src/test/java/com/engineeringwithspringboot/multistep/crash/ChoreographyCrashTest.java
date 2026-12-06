package com.engineeringwithspringboot.multistep.crash;

/** Episode 6: with an outbox, a crash after committing can't lose the next event. */
class ChoreographyCrashTest extends CrashContractTest {

    @Override
    protected String strategy() {
        return "choreography";
    }
}
