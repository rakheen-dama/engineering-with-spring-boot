package com.engineeringwithspringboot.jobscheduler.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.outside.World;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Users see why a run failed, and nothing of what is behind the gateway: no hosts, ports or exception texts. */
class ErrorsShownTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WORKER, "worker.timeouts.pay-out", "500ms");
    }

    @Test
    void whatUsersAreTold() {
        world().rule("build-report", new World.Rule(503, Duration.ZERO));
        assertThat(errorOf("ada", "build-report")).isEqualTo("build-report answered 503");

        world().rule("pay-out", new World.Rule(200, Duration.ofSeconds(3)));
        assertThat(errorOf("bob", "pay-out")).isEqualTo("pay-out took too long to answer");

        system.stop(Node.OUTSIDE);
        assertThat(errorOf("cleo", "send-email")).isEqualTo("send-email could not be reached");
    }

    private String errorOf(String user, String task) {
        api.now(user, task, "job");
        eventually("the run", () -> api.status(user), "RETRYING");
        return api.runs(user).getFirst().error();
    }
}
