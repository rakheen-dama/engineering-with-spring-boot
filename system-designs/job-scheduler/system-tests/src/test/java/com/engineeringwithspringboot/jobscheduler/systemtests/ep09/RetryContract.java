package com.engineeringwithspringboot.jobscheduler.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Deaths;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.jobscheduler.outside.World;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Episode 9: a task that will never succeed. Four attempts, further and further apart, and then the user hears of it. */
abstract class RetryContract extends SystemTest {

    private static final int ATTEMPTS = 4;

    private final Deaths workers = new Deaths();

    /** worker.retry */
    abstract String retry();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.nodes(Node.OUTSIDE, Node.WORKER, Node.SCHEDULE).bean(Service.WORKER, workers)
                .set(Service.WORKER, "worker.retry", retry()).set(Service.WORKER, "worker.backoff", "1s,2s,3s")
                .set(Service.WORKER, "worker.visibility-timeout", "2s");
    }

    @Test
    void aFailingTaskIsGivenUp() {
        world().rule("pay-out", new World.Rule(503, Duration.ZERO));
        api.now("ada", "pay-out", "in vain");
        eventually("gave up, or is still at it after " + ATTEMPTS + " attempts",
                () -> calls("in vain").size() > ATTEMPTS || api.status("ada").equals("FAILED"), true);

        var calls = calls("in vain");
        System.out.printf("episode 9, %s: %d calls, the run is %s%n", retry(), calls.size(), api.status("ada"));
        assertThat(calls).as("attempts").hasSize(ATTEMPTS);
        for (int i = 1; i < ATTEMPTS; i++) {
            assertThat(Duration.between(calls.get(i - 1).at(), calls.get(i).at())).as("pause %d", i)
                    .isGreaterThanOrEqualTo(Duration.ofMillis(1_000 * i - 100));
        }
        assertThat(api.runs("ada").getFirst().error()).contains("503");
    }

    /** Nothing was paid: only a 2xx says that something was. */
    @Test
    void aRedirectIsNotASuccess() {
        world().rule("build-report", new World.Rule(302, Duration.ZERO));
        api.now("cleo", "build-report", "elsewhere");
        eventually("the run", () -> api.runs("cleo").getFirst().status(), "RETRYING");
    }

    /** No exception to catch and nobody left to count: the message has to do it. */
    @Test
    void aTaskThatKillsItsWorkerIsGivenUpToo() {
        workers.beforeCalling((run, attempt) -> {
            if (run.parameters().contains("deadly")) {
                throw new Deaths.Died();
            }
        });
        api.now("bob", "send-email", "deadly");
        within(Duration.ofSeconds(25), "the run", () -> api.status("bob"), "FAILED");
        assertThat(workers.started().stream().filter(run -> run.userId().equals("bob"))).as("attempts")
                .hasSize(ATTEMPTS);
    }
}
