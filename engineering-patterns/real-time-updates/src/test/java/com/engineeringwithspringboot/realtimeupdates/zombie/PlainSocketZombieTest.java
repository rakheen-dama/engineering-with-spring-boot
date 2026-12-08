package com.engineeringwithspringboot.realtimeupdates.zombie;

import org.junit.jupiter.api.Tag;

/** Episode 5: no heartbeat, so the silent client stays registered forever. Expected to FAIL. */
@Tag("known-broken")
class PlainSocketZombieTest extends ZombieContractTest {

    @Override
    protected String strategy() {
        return "websocket-naive";
    }
}
