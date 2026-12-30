package com.engineeringwithspringboot.showcase.uber.city.concert;

import com.engineeringwithspringboot.showcase.uber.city.concert.Concert.End;
import com.engineeringwithspringboot.showcase.uber.city.kerbline.Kerbline;
import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.http.HttpMethod;

/** One of the concert's riders, with the rider's app (contracts/phone.md, "What a rider's page asks"). */
final class Fan {

    private static final long LOOKS_EVERY_MILLIS = 2_000;

    private final String id;
    private final String name;
    private final Kerbline kerbline;

    Fan(int number, Kerbline kerbline) {
        this.id = "fan-" + number;
        this.name = "Fan " + number;
        this.kerbline = kerbline;
    }

    /** Whether they can come: known to Kerbline, and without a ride. */
    boolean free() {
        if (!kerbline.say(id, HttpMethod.PUT, "/api/me", Map.of("name", name)).ok()) {
            return false;
        }
        var current = kerbline.say(id, HttpMethod.GET, "/api/rides/current", null);
        return current.ok() && !current.body().path("ride").isObject();
    }

    /** The fare's id, or null if there was no price after every try. */
    String price(Place from, Place to) {
        var fare = kerbline.say(id, HttpMethod.POST, "/api/fares", Map.of("pickup", from, "destination", to));
        return fare.ok() ? fare.body().path("fareId").asString() : null;
    }

    /** The ride's id, or null if there was none after every try. */
    String request(String fareId) {
        var ride = kerbline.say(id, HttpMethod.POST, "/api/rides", Map.of("fareId", fareId));
        return ride.ok() ? ride.body().path("rideId").asString() : null;
    }

    /** Looks at the ride until it is over, and says once how the search ended. */
    void follow(String rideId, Consumer<End> settled) throws InterruptedException {
        var address = "/api/rides/" + rideId;
        boolean told = false;
        while (true) {
            Thread.sleep(LOOKS_EVERY_MILLIS);
            var ride = kerbline.look(id, address);
            if (ride.status() == 404 || ride.refusedForGood()) {
                if (!told) {
                    settled.accept(End.FAILED);
                }
                return;
            }
            var status = ride.body().path("status").asString("");
            if (!ride.ok() || status.equals("MATCHING")) {
                continue;
            }
            if (!told) {                                             // nobody cancels a fan's search but the fan, who doesn't
                settled.accept(status.equals("NO_DRIVERS") ? End.NOBODY : End.MATCHED);
                told = true;
            }
            if (!status.equals("MATCHED") && !status.equals("PICKED_UP")) {
                return;
            }
            kerbline.look(id, address + "/car");
        }
    }
}
