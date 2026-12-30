package com.engineeringwithspringboot.jobscheduler.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Deaths;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.jobscheduler.outside.World;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Episode 8: two workers. One dies with a run in its hands; another has a run that takes long. Timeout: 3 s. */
abstract class VisibilityContract extends SystemTest {

    private final Deaths workers = new Deaths();

    /** worker.visibility */
    abstract String visibility();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.nodes(Node.OUTSIDE, Node.WORKER, Node.WORKER_2, Node.SCHEDULE).bean(Service.WORKER, workers)
                .set(Service.WORKER, "worker.visibility", visibility())
                .set(Service.WORKER, "worker.visibility-timeout", "3s");
    }

    @Test
    void aDeadWorkersRunIsTakenOverSoon() {
        workers.beforeCalling((run, attempt) -> {
            if (run.parameters().contains("fatal") && attempt == 1) {
                throw new Deaths.Died();
            }
        });
        api.now("ada", "send-email", "fatal");
        eventually("the run", () -> api.status("ada"), "DONE");
        assertThat(calls("fatal")).hasSize(1);
    }

    @Test
    void aLongRunIsDoneOnce() {
        world().rule("build-report", new World.Rule(200, Duration.ofSeconds(8)));
        api.now("bob", "build-report", "long");
        eventually("the run", () -> api.status("bob"), "DONE");
        System.out.printf("episode 8, %s: a run of 8 s was started %d times%n", visibility(), calls("long").size());
        assertThat(calls("long")).as("times it was started").hasSize(1);
    }
}
