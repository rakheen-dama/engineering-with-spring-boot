package com.engineeringwithspringboot.uber.systemtests.ep07;

import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** A message says which turn it is about. */
class DelayQueueTest extends SilentDriverContract {

    @Override
    String engine() {
        return "delay-queue";
    }

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.RIDE, "rides.match-within", "45s");
    }

    /** The only driver was found, and the offer failed on its way to ride-service. They haven't been asked yet. */
    @Test
    void anOfferThatFailedIsMadeAgain() throws IOException {
        var place = CENTRE.plus(50_000, 0);
        var ride = api.ride("ben", place);
        eventually("the search has begun", () -> offers.count("SELECT count(*) FROM outbox"), 0L);
        system.stop(Service.RIDE);
        driver("dee", place);
        hangUpOnce(Service.RIDE);
        system.start(Service.RIDE);
        eventually("the driver is asked after all", Duration.ofSeconds(40), () -> api.status("ben", ride), "MATCHED");
    }
}
