package com.engineeringwithspringboot.showcase.uber.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.matching.support.Instance;
import com.engineeringwithspringboot.showcase.uber.matching.support.PushStub.Phone;
import com.engineeringwithspringboot.showcase.uber.matching.support.Temporal;
import com.engineeringwithspringboot.showcase.uber.matching.support.World;
import org.junit.jupiter.api.Test;

/** Temporal comes late, and later it dies with a search in it. */
class TemporalAwayTest {

    @Test
    void requestsWaitForItAndSearchesGoOn() {
        var temporal = Temporal.notStarted();
        try (var world = new World(temporal.address()); var service = new Instance(world).awaitAlive()) {
            int area = World.area();
            world.driver("eli", area, 100, Phone.SILENT);
            world.driver("dee", area, 300, Phone.ACCEPT);
            int elsewhere = World.area();
            world.driver("finn", elsewhere, 100, Phone.ACCEPT);
            var early = world.request(elsewhere, java.time.Duration.ofMinutes(4));
            temporal.start();
            world.awaitStatus(early, "MATCHED", 30);

            var ada = world.request(area);
            world.awaitAsked(ada, "eli", 20);
            temporal.kill();
            temporal.startAgain();
            world.awaitStatus(ada, "MATCHED", 50);                           // gap 2: it is all in Postgres
            assertThat(world.rides.asked(ada)).containsExactly("eli", "dee");
            assertThat(World.overlapping(world.rides.offers(ada))).isEmpty();
            assertThat(service.log().split("Temporal isn't answering", -1).length - 1).as("said once each time").isBetween(1, 2);
        } finally {
            temporal.stop();
        }
    }
}
