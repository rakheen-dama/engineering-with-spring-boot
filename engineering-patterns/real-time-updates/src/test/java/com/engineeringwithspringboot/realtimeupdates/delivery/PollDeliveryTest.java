package com.engineeringwithspringboot.realtimeupdates.delivery;

/** Episode 2: a per-room sequence, handed out under the room's lock, delivers everything. */
class PollDeliveryTest extends DeliveryContractTest {

    @Override
    protected String strategy() {
        return "poll";
    }
}
