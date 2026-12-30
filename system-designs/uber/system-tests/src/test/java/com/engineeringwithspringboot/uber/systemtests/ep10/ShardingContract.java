package com.engineeringwithspringboot.uber.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.location.LocationStore;
import com.engineeringwithspringboot.uber.location.LocationStore.Ping;
import com.engineeringwithspringboot.uber.systemtests.support.Redis;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** 3,000 drivers in 60 by 60 km, on three Redis servers, and 150 riders who want the nearest one within 3 km. */
abstract class ShardingContract extends SystemTest {

    private static final int RADIUS = 3_000;

    private List<Place> drivers;
    private List<Place> riders;

    abstract String sharding();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.LOCATION, "location.sharding", sharding());
    }

    @BeforeAll
    void aCity() {
        var random = new Random(10);
        drivers = IntStream.range(0, 3_000).mapToObj(i -> somewhere(random)).toList();
        riders = IntStream.range(0, 150).mapToObj(i -> somewhere(random)).toList();
        IntStream.range(0, drivers.size()).parallel().forEach(i -> ping("d" + i, 1, drivers.get(i)));
    }

    @Test
    void theNearestDriverIsFoundAcrossEveryBorder() {
        int wrong = 0;
        for (var rider : riders) {
            var nearest = IntStream.range(0, drivers.size()).boxed()
                    .min(Comparator.comparingDouble(i -> rider.metresTo(drivers.get(i)))).orElseThrow();
            var truth = rider.metresTo(drivers.get(nearest)) <= RADIUS ? List.of("d" + nearest) : List.of();
            wrong += near(rider, 1).equals(truth) ? 0 : 1;
        }
        System.out.println(sharding() + ": " + wrong + " of 150 riders were not told of their nearest driver");
        assertThat(wrong).as("riders who weren't told of their nearest driver").isZero();
    }

    /** One call to a server is one script, whatever it does there. */
    @Test
    void onlyTheShardsItNeeds() {
        long before = Redis.calls("eval");
        riders.forEach(rider -> near(rider, 10));
        double asked = (Redis.calls("eval") - before) / 150.0;
        System.out.printf("%s: %.2f of 3 shards asked per search%n", sharding(), asked);
        assertThat(asked).as("shards asked per search").isLessThan(2);
    }

    static Place somewhere(Random random) {
        return CENTRE.plus(random.nextDouble(-30_000, 30_000), random.nextDouble(-30_000, 30_000));
    }

    void ping(String driver, long seq, Place at) {
        system.bean(Service.LOCATION, LocationStore.class).ping(new Ping(driver, "s", seq, at.lat(), at.lng()));
    }

    List<String> near(Place at, int limit) {
        return system.bean(Service.LOCATION, LocationStore.class).nearby(at.lat(), at.lng(), RADIUS, limit).stream()
                .map(LocationStore.Nearby::driverId).toList();
    }
}
