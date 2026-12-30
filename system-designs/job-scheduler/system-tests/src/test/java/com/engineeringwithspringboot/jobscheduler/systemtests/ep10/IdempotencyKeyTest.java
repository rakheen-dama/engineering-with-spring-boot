package com.engineeringwithspringboot.jobscheduler.systemtests.ep10;

/** Every attempt says which run it is, and the mail system knows that it has had that one. */
class IdempotencyKeyTest extends EffectsContract {

    @Override
    String effects() {
        return "idempotency-key";
    }
}
