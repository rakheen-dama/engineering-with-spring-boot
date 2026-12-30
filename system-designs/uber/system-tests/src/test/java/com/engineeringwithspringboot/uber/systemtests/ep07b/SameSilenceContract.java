package com.engineeringwithspringboot.uber.systemtests.ep07b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.phone.Phone.Behaviour;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Two drivers nearest to the station have left their phones in the car; ten a little further off are waiting for work. Five
 * riders come out, one after the other. The willing drivers leave with their riders, the silent ones stay: they are
 * the nearest for everybody. Finding that out once is bad luck.
 */
abstract class SameSilenceContract extends SystemTest {

    private static final int RIDERS = 5;

    abstract String noAnswer();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.RIDE, "rides.no-answer", noAnswer());
    }

    @Test
    void aSilentDriverCostsOneRiderTheirTime() {
        driver("silent-1", CENTRE.plus(50, 0)).behaves(Behaviour.SILENT);
        driver("silent-2", CENTRE.plus(100, 0)).behaves(Behaviour.SILENT);
        IntStream.range(0, 10).forEach(i -> driver("willing-" + i, CENTRE.plus(500 + 20 * i, 0)));
        for (int i = 0; i < RIDERS; i++) {
            var rider = "rider-" + i;
            var ride = api.ride(rider, CENTRE);
            eventually(rider + " has a driver", Duration.ofSeconds(15), () -> api.status(rider, ride), "MATCHED");
        }
        long unanswered = offers.all().stream().filter(o -> o.driverId().startsWith("silent-")).count();
        System.out.println(noAnswer() + ": " + unanswered + " offers to two silent drivers, for " + RIDERS + " riders");
        assertThat(unanswered).as("offers to the two drivers who don't answer").isEqualTo(2);
    }
}
