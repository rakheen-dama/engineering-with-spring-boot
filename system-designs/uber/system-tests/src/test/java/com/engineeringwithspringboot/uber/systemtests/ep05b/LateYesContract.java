package com.engineeringwithspringboot.uber.systemtests.ep05b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.city.phone.Phone.Behaviour;
import com.engineeringwithspringboot.uber.systemtests.support.Offers.Offer;
import com.engineeringwithspringboot.uber.systemtests.support.Redis;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * With the Redis lock, whose limits these are: it can end before the answer arrives, and it can get lost. Whatever
 * happened to it, a driver has one ride, a ride one driver, and everybody who was too late is told so.
 */
abstract class LateYesContract extends SystemTest {

    abstract String assign();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.RIDE, "rides.assign", assign()).set(Service.MATCHING, "matching.offer-lock", "redis-ttl")
                .set(Service.MATCHING, "matching.offer-window", "3s");
    }

    /** The phone was in a tunnel: the yes to Ada arrives after Dee has said yes to Ben. */
    @Test
    void aYesAfterTheWindow() {
        var dee = driver("dee", CENTRE).behaves(Behaviour.BY_HAND);
        var ada = api.ride("ada", CENTRE);
        eventually("Dee is asked by Ada", () -> dee.offers().size(), 1);
        var ben = api.ride("ben", CENTRE);
        eventually("then by Ben", () -> dee.offers().size(), 2);

        assertThat(dee.answer(dee.offers().get(1), true)).as("yes to Ben").isEqualTo(200);
        assertThat(dee.answer(dee.offers().get(0), true)).as("yes to Ada, too late").isEqualTo(409);
        assertThat(ridesOf("dee")).containsExactly(ben);
        assertThat(api.status("ada", ada)).isNotEqualTo("MATCHED");
    }

    /** Redis failed over to a replica that hadn't seen the lock yet. */
    @Test
    void aLostLock() throws Exception {
        var place = CENTRE.plus(50_000, 0);
        var eli = driver("eli", place).behaves(Behaviour.BY_HAND);
        api.ride("cas", place);
        eventually("Eli is asked", () -> eli.offers().size(), 1);
        Redis.forget(system.matchPrefix());
        api.ride("dan", place);
        eventually("and asked again at once: the lock is gone", () -> eli.offers().size(), 2);
        assertThat(offers.overlapping(Offer::driverId)).as("two offers open at once, for the same driver").isNotEmpty();

        assertThat(together(() -> eli.answer(eli.offers().get(0), true), () -> eli.answer(eli.offers().get(1), true)))
                .as("yes to both").containsExactlyInAnyOrder(200, 409);
        assertThat(ridesOf("eli")).hasSize(1);
    }

    @Test
    void aYesAndACancellationAtTheSameMoment() throws Exception {
        int cancelled = 0;
        for (int i = 0; i < 12; i++) {
            var place = new Place(CENTRE.lat() + 1 + i, CENTRE.lng());
            var driver = driver("racer-" + i, place).behaves(Behaviour.BY_HAND);
            var rider = "rider-" + i;
            var ride = api.ride(rider, place);
            eventually("the driver is asked", () -> driver.offers().size(), 1);
            var answers = together(() -> driver.answer(driver.offers().getFirst(), true),
                    () -> api.call(HttpMethod.POST, rider, "/v1/rides/" + ride + "/cancel", null).status());
            var status = api.status(rider, ride);
            assertThat(List.of(answers.get(0), answers.get(1), status)).as("yes, cancel, and the ride after round " + i)
                    .isIn(List.of(200, 409, "MATCHED"), List.of(409, 204, "CANCELLED"));
            cancelled += status.equals("CANCELLED") ? 1 : 0;
        }
        System.out.println(assign() + ": " + cancelled + " of 12 races won by the cancellation");
    }

    private List<UUID> ridesOf(String driver) {
        var rides = new ArrayList<UUID>();
        try (var connection = system.rides(); var statement = connection.createStatement();
             var rows = statement.executeQuery(
                     "SELECT id FROM rides WHERE status IN ('MATCHED', 'PICKED_UP') AND driver_id = '" + driver + "'")) {
            while (rows.next()) {
                rides.add(rows.getObject(1, UUID.class));
            }
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        return rides;
    }

    private static List<Integer> together(Callable<Integer> a, Callable<Integer> b) throws Exception {
        var go = new CountDownLatch(1);
        try (var both = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = both.submit(() -> {
                go.await();
                return a.call();
            });
            var second = both.submit(() -> {
                go.await();
                return b.call();
            });
            go.countDown();
            return List.of(first.get(), second.get());
        }
    }
}
