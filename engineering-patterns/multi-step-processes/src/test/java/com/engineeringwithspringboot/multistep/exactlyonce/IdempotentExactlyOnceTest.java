package com.engineeringwithspringboot.multistep.exactlyonce;

/** Episode 3: idempotency keys and email markers make repeated steps harmless. */
class IdempotentExactlyOnceTest extends ExactlyOnceContractTest {

    @Override
    protected String strategy() {
        return "idempotent";
    }
}
