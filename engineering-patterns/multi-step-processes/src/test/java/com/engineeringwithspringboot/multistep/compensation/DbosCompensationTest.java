package com.engineeringwithspringboot.multistep.compensation;

/** Episode 10: a hand-written undo list, run newest first. */
class DbosCompensationTest extends CompensationContractTest {

    @Override
    protected String strategy() {
        return "dbos";
    }
}
