package com.engineeringwithspringboot.multistep.exactlyonce;

/** Episode 10: DBOS runs a step again if it died before saving the result, so steps are idempotent. */
class DbosExactlyOnceTest extends ExactlyOnceContractTest {

    @Override
    protected String strategy() {
        return "dbos";
    }
}
