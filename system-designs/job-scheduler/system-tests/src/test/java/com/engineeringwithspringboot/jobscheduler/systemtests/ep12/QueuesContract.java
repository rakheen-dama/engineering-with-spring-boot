package com.engineeringwithspringboot.jobscheduler.systemtests.ep12;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.jobscheduler.outside.World;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Episode 12: a worker with four slots, six reports that take ten seconds each, and then four emails. */
abstract class QueuesContract extends SystemTest {

    /** worker.queues */
    abstract String queues();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WORKER, "worker.queues", queues())
                .set(Service.WORKER, "worker.fast-slots", 2).set(Service.WORKER, "worker.slow-slots", 2);
    }

    @Test
    void emailsDoNotWaitForReports() {
        world().rule("build-report", new World.Rule(200, Duration.ofSeconds(10)));
        for (int i = 0; i < 6; i++) {
            api.now("ada", "build-report", "report");
        }
        eventually("reports under way", () -> calls("report").size() >= 2, true);
        sleep(Duration.ofSeconds(1));                                      // whatever slots they can get, they have
        for (int i = 0; i < 4; i++) {
            api.now("bob", "send-email", "email");
        }
        within(Duration.ofSeconds(5), "emails sent while the reports are being built", () -> calls("email").size(), 4);
    }
}
