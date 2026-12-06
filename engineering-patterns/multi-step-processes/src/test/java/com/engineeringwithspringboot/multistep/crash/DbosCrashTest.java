package com.engineeringwithspringboot.multistep.crash;

/** Episode 10: a step that dies mid-way is retried, and is idempotent. (A real process restart is DbosRestartTest.) */
class DbosCrashTest extends CrashContractTest {

    @Override
    protected String strategy() {
        return "dbos";
    }
}
