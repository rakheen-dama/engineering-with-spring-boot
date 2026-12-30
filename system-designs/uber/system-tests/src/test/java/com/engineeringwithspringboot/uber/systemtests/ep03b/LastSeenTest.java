package com.engineeringwithspringboot.uber.systemtests.ep03b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.location.LocationStore;
import com.engineeringwithspringboot.uber.location.LocationStore.Ping;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A second sorted set knows when each driver was last seen. */
class LastSeenTest extends GhostContract {

    private static final Place ELSEWHERE = CENTRE.plus(80_000, 0);

    @Override
    String expiry() {
        return "last-seen";
    }

    /** Pings overtake each other in mobile networks. */
    @Test
    void aLatePingChangesNothing() {
        ping("dee", "monday", 1, ELSEWHERE);
        ping("dee", "monday", 3, ELSEWHERE.plus(2_000, 0));
        ping("dee", "monday", 2, ELSEWHERE.plus(1_000, 0));
        assertThat(near(ELSEWHERE.plus(2_000, 0), 10)).as("where the newest one said").containsExactly("dee");

        ping("dee", "tuesday", 1, ELSEWHERE);
        assertThat(near(ELSEWHERE, 10)).as("the app was started again and counts from 1").containsExactly("dee");
    }

    @Test
    void whoComesBackIsFoundAgain() {
        var there = ELSEWHERE.plus(0, 50_000);
        ping("eli", "s", 1, there);
        clock.advance(Duration.ofSeconds(31));
        assertThat(near(there, 1_000)).isEmpty();
        ping("eli", "s", 2, there);
        assertThat(near(there, 1_000)).containsExactly("eli");
    }

    private void ping(String driver, String session, long seq, Place at) {
        system.bean(Service.LOCATION, LocationStore.class).ping(new Ping(driver, session, seq, at.lat(), at.lng()));
    }

    private List<String> near(Place at, int radius) {
        return system.bean(Service.LOCATION, LocationStore.class).nearby(at.lat(), at.lng(), radius, 10).stream()
                .map(LocationStore.Nearby::driverId).toList();
    }
}
