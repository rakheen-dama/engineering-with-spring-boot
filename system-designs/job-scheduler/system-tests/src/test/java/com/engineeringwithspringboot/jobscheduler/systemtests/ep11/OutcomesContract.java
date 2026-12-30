package com.engineeringwithspringboot.jobscheduler.systemtests.ep11;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Queue;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Test;

/** Episode 11: workers report by a queue that doesn't keep the order. */
abstract class OutcomesContract extends SimulatedTime {

    /** schedule.outcomes */
    abstract String outcomes();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.outcomes", outcomes());
    }

    @Test
    void whatIsDoneStaysDone() {
        var run = newRun("ada");
        report(run, "DONE", 2);
        report(run, "RETRYING", 1);
        eventually("the run", () -> api.status("ada"), "DONE");
        report(run, "FAILED", 4);                                       // a second message of the same run, given up
        eventually("the run", () -> api.status("ada"), "DONE");
    }

    @Test
    void theLaterAttemptCounts() {
        var run = newRun("bob");
        report(run, "RUNNING", 2);
        report(run, "RETRYING", 1);
        eventually("the run", () -> api.status("bob"), "RUNNING");
    }

    private String newRun(String user) {
        api.now(user, "send-email", "job");
        return api.runs(user).getFirst().runId();
    }

    /** And waits until it has been read. */
    private void report(String run, String status, int attempt) {
        Queue.send(system.queue("outcomes"), "{\"runId\":\"%s\",\"status\":\"%s\",\"attempt\":%d}"
                .formatted(run, status, attempt));
        eventually("outcomes left", () -> Queue.messages(system.queue("outcomes")), 0);
    }
}
