package com.engineeringwithspringboot.uber.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.phone.Phone.Behaviour;
import com.engineeringwithspringboot.uber.systemtests.support.Api;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * The concert is over. Eight people stand at the back exit, where the only drivers don't look at their phones; then 24
 * at the main gate, where 24 drivers are waiting. In the middle of it matching-service is restarted. Every ride comes to an
 * end, and at the main gate it is a good one.
 */
abstract class SurgeContract extends SystemTest {

    private static final int BACK = 8;
    private static final int MAIN = 24;

    @Test
    void nobodyIsForgottenAndNobodyWaitsForAnothersDriver() {
        var back = CENTRE.plus(40_000, 0);
        IntStream.range(0, 3).forEach(i -> driver("silent-" + i, back.plus(50 * i, 0)).behaves(Behaviour.SILENT));
        IntStream.range(0, MAIN).forEach(i -> driver("ready-" + i, CENTRE.plus(50 * i, 0))
                .thinksFor(Duration.ofMillis(300)));
        var backFares = IntStream.range(0, BACK).mapToObj(i -> api.fare("back-" + i, back)).toList();
        var mainFares = IntStream.range(0, MAIN).mapToObj(i -> api.fare("main-" + i, CENTRE)).toList();

        IntStream.range(0, BACK).parallel().forEach(i -> Api.rideOf(api.request("back-" + i, backFares.get(i))));
        eventually("the back exit's searches have begun", () -> offers.count("SELECT least(count(*), 1) FROM offers"), 1L);
        IntStream.range(0, MAIN).parallel().forEach(i -> Api.rideOf(api.request("main-" + i, mainFares.get(i))));
        system.stop(Service.MATCHING);
        system.start(Service.MATCHING);

        eventually("every ride is settled", Duration.ofSeconds(35), () -> rides("%", "MATCHING"), 0L);
        System.out.println("main gate: " + rides("main-%", "MATCHED") + " of " + MAIN + " matched");
        assertThat(rides("main-%", "MATCHED")).as("matched at the main gate, where a driver waits for everybody")
                .isEqualTo(MAIN);
        assertThat(rides("back-%", "NO_DRIVERS")).as("told that nobody comes, at the back exit").isEqualTo(BACK);
    }

    private long rides(String rider, String status) {
        return offers.count("SELECT count(*) FROM rides WHERE rider_id LIKE '" + rider + "' AND status = '" + status + "'");
    }

    /** The two ❌ options find the driver themselves, in a thread. */
    static void inAThread(SystemUnderTest.Builder system) {
        system.set(Service.MATCHING, "matching.engine", "thread");
    }
}
