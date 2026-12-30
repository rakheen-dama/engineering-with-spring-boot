package com.engineeringwithspringboot.jobscheduler.systemtests.ep09;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Test;

/** The timeout and the number of attempts are the queues' settings. A deploy that changes them finds the queues there. */
class NewSettingsTest extends SystemTest {

    private SystemUnderTest.Builder options;

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        options = system;
    }

    @Test
    void workersStartWithOtherSettingsOnTheSameQueues() {
        system.stop(Node.WORKER);
        api.now("ada", "send-email", "waiting");
        options.set(Service.WORKER, "worker.visibility-timeout", "10s").set(Service.WORKER, "worker.backoff", "1s");
        system.start(Node.WORKER);
        eventually("the run", () -> api.status("ada"), "DONE");
    }
}
