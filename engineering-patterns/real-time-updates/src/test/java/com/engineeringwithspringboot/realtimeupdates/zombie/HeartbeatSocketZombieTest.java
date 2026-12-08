package com.engineeringwithspringboot.realtimeupdates.zombie;

/** Episode 5: pings every 250 ms (test profile); no pong for 1 s and the connection is closed. */
class HeartbeatSocketZombieTest extends ZombieContractTest {

    @Override
    protected String strategy() {
        return "websocket";
    }
}
