package com.engineeringwithspringboot.jobscheduler.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Deaths;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Queue;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.jobscheduler.outside.World;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Episode 10: a run is done at least once. How many emails does Ada get? */
abstract class EffectsContract extends SystemTest {

    private final Deaths workers = new Deaths();

    /** worker.effects */
    abstract String effects();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.nodes(Node.OUTSIDE, Node.WORKER, Node.SCHEDULE).bean(Service.WORKER, workers)
                .set(Service.WORKER, "worker.effects", effects())
                .set(Service.WORKER, "worker.visibility-timeout", "2s");
    }

    @Test
    void theWorkerDiesRightAfterSending() {
        workers.afterCalling((run, attempt) -> {
            if (run.parameters().contains("sent, then dead") && attempt == 1) {
                throw new Deaths.Died();
            }
        });
        api.now("ada", "send-email", "sent, then dead");
        eventually("the run", () -> api.status("ada"), "DONE");
        assertThat(emails("sent, then dead")).as("emails").isEqualTo(1);
    }

    /** As when a watcher dies between sending and marking (episode 5), or SQS delivers twice. */
    @Test
    void theRunIsHandedOverTwice() {
        var body = """
                {"runId":"job-7@1767081600000","jobId":"job-7","userId":"bob","task":"send-email",
                 "parameters":"{\\"note\\":\\"twice\\"}","due":"%s"}""".formatted(Instant.now());
        Queue.send(system.queue("runs-fast"), body);
        eventually("the first", () -> emails("twice"), 1L);
        eventually("messages", () -> Queue.messages(system.queue("runs-fast")), 0);
        Queue.send(system.queue("runs-fast"), body);
        eventually("messages", () -> Queue.messages(system.queue("runs-fast")), 0);
        assertThat(emails("twice")).as("emails").isEqualTo(1);
    }

    private long emails(String note) {
        return calls(note).stream().filter(World.Call::effect).count();
    }
}
