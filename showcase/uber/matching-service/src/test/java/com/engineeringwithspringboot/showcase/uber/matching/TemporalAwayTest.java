package com.engineeringwithspringboot.showcase.uber.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.matching.support.Instance;
import com.engineeringwithspringboot.showcase.uber.matching.support.PushStub.Phone;
import com.engineeringwithspringboot.showcase.uber.matching.support.Temporal;
import com.engineeringwithspringboot.showcase.uber.matching.support.World;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

/** Temporal comes late, later it dies with a search in it, and then it is away for a minute. Takes its time, beside the other tests. */
@Execution(ExecutionMode.CONCURRENT)
class TemporalAwayTest {

    @Test
    void requestsWaitForItAndSearchesGoOn() throws InterruptedException {
        var temporal = Temporal.notStarted();
        try (var world = new World(temporal.address()); var service = new Instance(world).awaitAlive()) {
            int area = World.area();
            world.driver("eli", area, 100, Phone.SILENT);
            world.driver("dee", area, 300, Phone.ACCEPT);
            int elsewhere = World.area();
            world.driver("finn", elsewhere, 100, Phone.ACCEPT);
            var early = world.request(elsewhere, Duration.ofMinutes(4));
            assertThat(service.isReady()).isFalse();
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

            awayForAMinute(temporal, world, service);
        } finally {
            temporal.stop();
        }
    }

    /** What Temporal's client does by itself: it asks for work after longer and longer pauses, up to a minute. */
    private static void awayForAMinute(Temporal temporal, World world, Instance service) throws InterruptedException {
        int area = World.area();
        world.driver("eli-2", area, 100, Phone.SILENT);
        world.driver("dee-2", area, 300, Phone.ACCEPT);
        var open = world.request(area, Duration.ofMinutes(4));
        world.awaitAsked(open, "eli-2", 20);
        temporal.kill();
        await().atMost(Duration.ofSeconds(10)).until(() -> !service.isReady());
        Thread.sleep(Duration.ofSeconds(60));
        temporal.startAgain();
        int elsewhere = World.area();
        world.driver("finn-2", elsewhere, 100, Phone.ACCEPT);

        var back = temporal.awaitTakesWorkflows();
        var fresh = world.request(elsewhere);
        await().atMost(Duration.ofSeconds(70)).pollInterval(Duration.ofMillis(50)).until(service::isReady);
        int asking = temporal.pollers(world.settings().get("matching.temporal.task-queue"));
        await().atMost(Duration.ofSeconds(70)).pollInterval(Duration.ofMillis(50)).until(() -> world.location.searches(elsewhere) > 0
                && world.location.searchTimes(area).getLast().isAfter(back.minusSeconds(5)));
        assertThat(Duration.between(back, world.location.searchTimes(elsewhere).getFirst())).as("until the new search began")
                .isLessThan(Duration.ofSeconds(3));
        assertThat(Duration.between(back, world.location.searchTimes(area).stream().filter(back.minusSeconds(5)::isBefore).findFirst().orElseThrow()))
                .as("until the open one went on").isLessThan(Duration.ofSeconds(3));
        assertThat(asking).as("asking for work, when it said that it was ready").isPositive();
        world.awaitStatus(fresh, "MATCHED", 15);
        world.awaitStatus(open, "MATCHED", 15);
        assertThat(world.rides.asked(open)).containsExactly("eli-2", "dee-2");
        assertThat(world.rides.asked(fresh)).containsExactly("finn-2");
    }
}
