package com.engineeringwithspringboot.uber.systemtests.ep05;

/** The driver's row in ride-service says until when it is taken. */
class LeaseTest extends OfferLockContract {

    @Override
    String lock() {
        return "lease";
    }
}
