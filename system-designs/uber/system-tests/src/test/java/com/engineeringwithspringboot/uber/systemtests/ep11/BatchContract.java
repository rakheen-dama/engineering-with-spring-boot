package com.engineeringwithspringboot.uber.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.location.shard.Regions;
import com.engineeringwithspringboot.uber.systemtests.support.Api;
import com.engineeringwithspringboot.uber.systemtests.support.Offers.Offer;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Ten streets far apart, the same scene in each. Ada stands at 0 m, Ben at 600 m; there is a driver at 400 m and one at
 * -500 m. Ada asks up to two seconds before Ben, and her nearest driver is the one Ben needs: taking him sends the other one 1,100 m
 * to Ben. The other way round they drive 500 m and 200 m.
 */
abstract class BatchContract extends SystemTest {

    private static final int STREETS = 10;
    private static final double BEST = 700;

    abstract String assignment();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.MATCHING, "matching.assignment", assignment()).set(Service.MATCHING, "matching.batch-window", "4s")
                .set(Service.RIDE, "rides.match-within", "40s");
    }

    @Test
    void everybodyTogetherDrivesTheLeast() throws InterruptedException {
        var where = new HashMap<String, Place>();
        var streets = streets();
        for (int i = 0; i < STREETS; i++) {
            var street = streets.get(i);
            where.put("between-" + i, street.plus(0, 400));
            where.put("behind-" + i, street.plus(0, -500));
            where.put("ada-" + i, street);
            where.put("ben-" + i, street.plus(0, 600));
            driver("between-" + i, where.get("between-" + i));
            driver("behind-" + i, where.get("behind-" + i));
        }
        var adas = request("ada-", where);
        // Ben asks when all Adas have been given a driver, or while their batch is still open.
        for (int i = 0; i < 40 && offers.all().size() < STREETS; i++) {
            Thread.sleep(50);
        }
        var bens = request("ben-", where);
        var riders = new HashMap<UUID, String>();
        adas.forEach((rider, ride) -> riders.put(ride, rider));
        bens.forEach((rider, ride) -> riders.put(ride, rider));
        riders.forEach((ride, rider) -> eventually(rider + " has a driver", Duration.ofSeconds(15),
                () -> api.status(rider, ride), "MATCHED"));

        double metres = 0;
        for (Offer offer : offers.all()) {
            if ("ACCEPTED".equals(offer.outcome())) {
                metres += where.get(riders.get(offer.rideId())).metresTo(where.get(offer.driverId()));
            }
        }
        System.out.printf("%s: %.0f m driven to a street's two pickups%n", assignment(), metres / STREETS);
        assertThat(metres / STREETS).as("metres driven to a street's two pickups").isLessThanOrEqualTo(BEST * 1.1);
    }

    private Map<String, UUID> request(String who, Map<String, Place> where) {
        var fares = new HashMap<String, UUID>();
        IntStream.range(0, STREETS).forEach(i -> fares.put(who + i, api.fare(who + i, where.get(who + i))));
        var rides = new java.util.concurrent.ConcurrentHashMap<String, UUID>();
        fares.entrySet().parallelStream().forEach(fare ->
                rides.put(fare.getKey(), Api.rideOf(api.request(fare.getKey(), fare.getValue()))));
        return rides;
    }

    /** Each inside one region: a batch is per region, and what happens at borders is not this lesson. */
    private List<Place> streets() {
        var regions = system.bean(Service.LOCATION, Regions.class);
        var streets = new ArrayList<Place>();
        for (int i = 0; streets.size() < STREETS; i++) {
            var street = CENTRE.plus(25_000 * i, 0);
            if (regions.of(street.lat(), street.lng()).equals(regions.of(street.lat(), street.plus(0, 600).lng()))) {
                streets.add(street);
            }
        }
        return streets;
    }
}
