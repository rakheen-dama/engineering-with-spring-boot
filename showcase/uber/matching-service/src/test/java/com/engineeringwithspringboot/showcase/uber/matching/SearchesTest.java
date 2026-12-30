package com.engineeringwithspringboot.showcase.uber.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.matching.support.PushStub.Phone;
import com.engineeringwithspringboot.showcase.uber.matching.support.World;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The service as it runs, on a real Temporal and a real Kafka. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=matching-service", "management.server.port=0", "management.tracing.export.enabled=false", "LOG_FORMAT="})
@DirtiesContext
class SearchesTest {

    private static final World WORLD = new World();

    @DynamicPropertySource
    static void world(DynamicPropertyRegistry registry) {
        WORLD.settings().forEach((name, value) -> registry.add(name, () -> value));
    }

    @AfterAll
    static void close() {
        WORLD.close();
    }

    /** Kafka delivers at least once: before, during and after the search. */
    @Test
    void aRequestThatIsDeliveredTwice() {
        int area = World.area();
        WORLD.driver("dee-1", area, 100, Phone.ACCEPT);
        WORLD.driver("eli-1", area, 200, Phone.ACCEPT);
        var ride = WORLD.request(area);
        var again = Instant.now().plusSeconds(60);
        WORLD.requestEvent(ride, area, again);
        WORLD.awaitStatus(ride, "MATCHED", 20);
        WORLD.awaitStarted();
        // Its search has ended once ride-service has nothing more to refuse; a second one would look around again.
        await().pollDelay(Duration.ofSeconds(1)).until(() -> true);
        long searches = WORLD.location.searches(area);
        WORLD.requestEvent(ride, area, again);
        WORLD.awaitStarted();
        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(4)).until(() -> WORLD.location.searches(area) == searches);
        assertThat(WORLD.rides.asked(ride)).containsExactly("dee-1");
    }

    /** J5.3: after its time the search asks nobody. */
    @Test
    void anOldRequest() {
        int area = World.area();
        WORLD.driver("dee-2", area, 100, Phone.ACCEPT);
        var ride = WORLD.request(area, Duration.ofSeconds(-30));
        WORLD.awaitStatus(ride, "NO_DRIVERS", 15);
        assertThat(WORLD.rides.asked(ride)).isEmpty();
        assertThat(WORLD.location.searches(area)).isZero();
    }

    /** J4.1: the rider cancels while a driver has the offer; the search ends at once, and the driver can be asked by the next. */
    @Test
    void aRiderCancelsAndTheNextOneAsks() {
        int area = World.area();
        WORLD.driver("dee-3", area, 100, Phone.SILENT);
        var ada = WORLD.request(area);
        WORLD.awaitAsked(ada, "dee-3", 20);
        WORLD.rides.cancel(ada);
        WORLD.push.phone("dee-3", Phone.ACCEPT);
        var ben = WORLD.request(area);
        WORLD.awaitStatus(ben, "MATCHED", 15);
        assertThat(WORLD.rides.asked(ada)).containsExactly("dee-3");
    }

    /** The lesson's NobodyYet: location-service can't say, then nobody is there, then somebody is. */
    @Test
    void nobodyYet() {
        int area = World.area();
        WORLD.location.unavailable(true);
        UUID ride;
        try {
            ride = WORLD.request(area);
            await().atMost(Duration.ofSeconds(15)).until(() -> WORLD.location.searches(area) >= 2);
        } finally {
            WORLD.location.unavailable(false);
        }
        await().pollDelay(Duration.ofSeconds(1)).until(() -> true);
        WORLD.driver("dee-4", area, 9_000, Phone.ACCEPT);
        WORLD.awaitStatus(ride, "MATCHED", 15);
    }

    /** J7.2: the push provider refuses everything for a while. Nobody is put to rest, and nobody is asked in a tight loop. */
    @Test
    void thePushProviderRefuses() {
        int area = World.area();
        WORLD.driver("dee-5", area, 100, Phone.ACCEPT);
        UUID ride;
        WORLD.push.refuses(true);
        try {
            ride = WORLD.request(area);
            await().atMost(Duration.ofSeconds(25)).until(() -> WORLD.rides.offers(ride).size() >= 3);
            assertThat(WORLD.rides.offers(ride).getLast().offeredAt()).isAfter(WORLD.rides.offers(ride).getFirst().offeredAt().plusSeconds(4));
        } finally {
            WORLD.push.refuses(false);
        }
        WORLD.awaitStatus(ride, "MATCHED", 12);
        assertThat(WORLD.rides.rests("dee-5")).isFalse();
        assertThat(WORLD.rides.offers(ride).subList(0, 3)).extracting("outcome").containsOnly("WITHDRAWN");
    }

    /**
     * 119 at one corner behind somebody who changes their mind, 130 drivers: more than one round takes. Who has left can't be
     * answered, and that mustn't end the batch for those behind them.
     */
    @Test
    void aCrowdBehindSomebodyWhoLeaves() {
        int area = World.area();
        for (int i = 0; i < 130; i++) {
            WORLD.driver("corner-" + i, area, 10 * i, Phone.ACCEPT);
        }
        var leaver = WORLD.request(area);
        await("they have looked, and joined").atMost(Duration.ofSeconds(15)).until(() -> WORLD.location.searches(area) >= 1);
        WORLD.rides.cancel(leaver);
        var crowd = new ArrayList<UUID>();
        for (int i = 0; i < 119; i++) {
            crowd.add(WORLD.request(area));
        }
        crowd.forEach(ride -> WORLD.awaitStatus(ride, "MATCHED", 45));
        assertThat(crowd.stream().map(WORLD.rides::driver)).doesNotHaveDuplicates();
        assertThat(WORLD.rides.status(leaver)).isEqualTo("CANCELLED");
        long offers = crowd.stream().mapToLong(ride -> WORLD.rides.offers(ride).size()).sum();
        assertThat(offers).as("offers for 119 rides").isLessThan(200);
    }

    @Test
    void whatCannotBeReadIsPassedOver() {
        int area = World.area();
        WORLD.driver("dee-6", area, 100, Phone.ACCEPT);
        for (var topic : new String[] {"requests", "updates"}) {
            for (int partition = 0; partition < 8; partition++) {
                WORLD.event(topic, "k" + partition, "secret nonsense");
                WORLD.event(topic, "k" + partition, "{\"rideId\":\"" + UUID.randomUUID() + "\",\"lat\":91,\"lng\":1,\"matchBy\":\"2026-12-30T09:01:00Z\"}");
                WORLD.event(topic, "k" + partition, null);
            }
        }
        WORLD.awaitStatus(WORLD.request(area), "MATCHED", 20);
    }
}
