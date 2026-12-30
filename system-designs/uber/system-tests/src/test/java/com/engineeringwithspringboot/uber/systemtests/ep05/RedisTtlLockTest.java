package com.engineeringwithspringboot.uber.systemtests.ep05;

/** A key that Redis deletes when the window ends. */
class RedisTtlLockTest extends OfferLockContract {

    @Override
    String lock() {
        return "redis-ttl";
    }
}
