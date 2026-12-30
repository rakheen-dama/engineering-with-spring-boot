package com.engineeringwithspringboot.uber.systemtests.ep07;

/** A message says which turn it is about. */
class DelayQueueTest extends SilentDriverContract {

    @Override
    String engine() {
        return "delay-queue";
    }
}
