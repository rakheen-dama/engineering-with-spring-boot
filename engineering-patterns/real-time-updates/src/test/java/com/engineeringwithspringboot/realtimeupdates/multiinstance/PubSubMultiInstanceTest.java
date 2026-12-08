package com.engineeringwithspringboot.realtimeupdates.multiinstance;

/** Episode 6: Redis pub/sub, one channel per room, reaches every instance with a client in the room. */
class PubSubMultiInstanceTest extends MultiInstanceContractTest {

    @Override
    protected String fanout() {
        return "pubsub";
    }
}
