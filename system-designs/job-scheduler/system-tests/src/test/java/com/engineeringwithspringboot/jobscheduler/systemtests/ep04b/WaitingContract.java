package com.engineeringwithspringboot.jobscheduler.systemtests.ep04b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Episode 4b: two slots, four runs for later, and then one for now. */
abstract class WaitingContract extends SystemTest {

    /** schedule.waiting */
    abstract String waiting();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.waiting", waiting()).set(Service.WORKER, "worker.fast-slots", 2);
    }

    @Test
    void aRunThatIsDueDoesNotWaitForOnesThatAreNot() {
        var later = Instant.now().plusSeconds(7);
        for (int i = 0; i < 4; i++) {
            api.at("ada", "send-email", "later", later);
        }
        sleep(Duration.ofSeconds(1));                                       // whoever takes them has taken them
        api.now("ada", "send-email", "now");

        within(Duration.ofSeconds(20), "calls", () -> world().calls().size(), 5);
        assertThat(world().calls().getFirst().parameters()).as("the first run to start").contains("now");
        assertThat(world().calls()).as("none starts early")
                .allSatisfy(call -> assertThat(call.late()).isGreaterThanOrEqualTo(Duration.ZERO));
    }
}
