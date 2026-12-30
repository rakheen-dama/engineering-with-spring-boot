package com.engineeringwithspringboot.uber.systemtests.ep04;

/** By distance, and at least every 20 seconds. */
class AdaptivePingsTest extends PingContract {

    @Override
    String pings() {
        return "adaptive";
    }
}
