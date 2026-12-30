package com.engineeringwithspringboot.uber.systemtests.ep02;

/** A fare buys one ride, and a unique column says so. */
class FareOnceTest extends DoubleTapContract {

    @Override
    String request() {
        return "fare-once";
    }
}
