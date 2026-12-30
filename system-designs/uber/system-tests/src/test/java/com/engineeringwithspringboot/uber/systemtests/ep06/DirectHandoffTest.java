package com.engineeringwithspringboot.uber.systemtests.ep06;

import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ ride-service calls, matching-service remembers in its threads: the restart forgets them all. */
@Tag("known-broken")
class DirectHandoffTest extends SurgeContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        inAThread(system);
        system.set(Service.RIDE, "rides.handoff", "direct");
    }
}
