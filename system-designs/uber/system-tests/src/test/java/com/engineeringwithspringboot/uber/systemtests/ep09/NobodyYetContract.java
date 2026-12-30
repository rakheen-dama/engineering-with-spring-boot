package com.engineeringwithspringboot.uber.systemtests.ep09;

import com.engineeringwithspringboot.uber.systemtests.support.Redis;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** A search that finds nobody, because nobody can be seen at the moment. The rider has up to 25 s. */
abstract class NobodyYetContract extends SystemTest {

    abstract String onEmpty();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.MATCHING, "matching.on-empty", onEmpty()).set(Service.RIDE, "rides.match-within", "25s");
    }

    @Test
    void locationServiceIsDownForAMoment() throws IOException {
        var place = CENTRE.plus(50_000, 0);
        driver("eli", place);
        system.stop(Service.LOCATION);
        var ride = api.ride("ben", place);
        aSearchFails();
        system.start(Service.LOCATION);
        eventually("it is back, and so is the driver", Duration.ofSeconds(25), () -> api.status("ben", ride), "MATCHED");
    }

    /** Redis lost its memory; the drivers come back one heartbeat at a time. */
    @Test
    void thePositionsAreGoneForAMoment() throws InterruptedException {
        var dee = driver("dee", CENTRE);
        Redis.forget(system.geoPrefix());
        var ride = api.ride("ada", CENTRE);
        Thread.sleep(1_000);
        dee.ping(clock.instant());
        eventually("the driver is seen again", Duration.ofSeconds(20), () -> api.status("ada", ride), "MATCHED");
    }

    /** Takes matching-service's call on location-service's port, and hangs up. */
    private void aSearchFails() throws IOException {
        try (var port = new ServerSocket(system.uri(Service.LOCATION).getPort(), 1, InetAddress.getByName("127.0.0.1"))) {
            port.setSoTimeout(10_000);
            port.accept().close();
        }
    }
}
