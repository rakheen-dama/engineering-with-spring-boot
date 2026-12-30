package com.engineeringwithspringboot.jobscheduler.systemtests.ep03c;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Deaths;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Gate;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Queue;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * A worker that can't renew its message ({@code worker.visibility=short} stands in for that) is slower than its timeout, and
 * SQS gives the same message to another. When the first one finishes, the lock is the second one's.
 */
class LateWorkerTest extends SystemTest {

    private final Deaths workers = new Deaths();
    private final Gate first = new Gate();
    private final Gate second = new Gate();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.bean(Service.WORKER, workers).set(Service.WORKER, "worker.visibility", "short")
                .set(Service.WORKER, "worker.visibility-timeout", "4s");
    }

    @Test
    void theFirstOneLeavesTheSecondOnesLockAlone() {
        workers.beforeCalling((run, attempt) -> {
            if (run.runId().equals("job-1@1")) {
                (attempt == 1 ? first : second).pass();
            }
        });
        try {
            send(1);
            first.awaitArrival();
            second.awaitArrival();
            first.open();
            eventually("calls", () -> world().calls().size(), 1);
            sleep(Duration.ofMillis(500));                                  // it has done with the lock what it does

            send(2);
            sleep(Duration.ofSeconds(2));
            assertThat(workers.started()).as("the job's next run").noneMatch(run -> run.runId().equals("job-1@2"));
        } finally {
            first.open();
            second.open();
        }
    }

    private void send(int number) {
        Queue.send(system.queue("runs-fast"), """
                {"runId":"job-1@%d","jobId":"job-1","userId":"bob","task":"send-email","parameters":"{}","due":"%s",
                 "overlap":"SKIP"}""".formatted(number, Instant.now()));
    }
}
