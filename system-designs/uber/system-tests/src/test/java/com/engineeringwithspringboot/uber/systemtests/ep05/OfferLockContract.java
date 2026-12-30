package com.engineeringwithspringboot.uber.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.phone.Phone.Behaviour;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.uber.systemtests.support.Offers.Offer;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * A driver is asked about one ride at a time, by two matching instances; and a driver who was being asked when both of
 * them were restarted hears of rides again.
 */
abstract class OfferLockContract extends SystemTest {

    abstract String lock();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.twoMatchingInstances().set(Service.MATCHING, "matching.offer-lock", lock())
                .set(Service.RIDE, "rides.match-within", "10s")
                .set(Service.RIDE, "rides.no-answer", "ask-again");      // the lock alone; episode 7b is about the rest
    }

    @Test
    void neverTwoOffersAtOnce() {
        IntStream.range(0, 5).forEach(i -> driver("silent-" + i, CENTRE.plus(100 * i, 0)).behaves(Behaviour.SILENT));
        var fares = IntStream.range(0, 20).mapToObj(i -> api.fare("rider-" + i, CENTRE)).toList();
        var rides = IntStream.range(0, 20).parallel()
                .mapToObj(i -> com.engineeringwithspringboot.uber.systemtests.support.Api.rideOf(
                        api.request("rider-" + i, fares.get(i)))).toList();
        eventually("every search ends", Duration.ofSeconds(25), () -> open(rides), 0L);
        assertThat(offers.all().stream().filter(o -> o.driverId().startsWith("silent-")).count())
                .as("the five were kept busy").isGreaterThanOrEqualTo(10);
        assertThat(offers.overlapping(Offer::driverId)).as("offers open at the same time for one driver").isEmpty();
    }

    @Test
    void aRestartDoesNotCostADriverTheirJob() {
        var place = CENTRE.plus(50_000, 0);
        var dee = driver("dee", place).behaves(Behaviour.SILENT);
        api.ride("ada", place);
        eventually("Dee is asked", () -> dee.offers().size(), 1);
        system.stop(Service.MATCHING);
        system.stop(Service.MATCHING_2);
        system.start(Service.MATCHING);
        system.start(Service.MATCHING_2);
        var next = api.ride("ben", place);
        eventually("Dee is asked again, by Ben", Duration.ofSeconds(9), () -> offers.of(next).size(), 1);
    }

    private long open(java.util.List<UUID> rides) {
        return offers.count("SELECT count(*) FROM rides WHERE status = 'MATCHING' AND id IN ('"
                + rides.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining("','")) + "')");
    }
}
