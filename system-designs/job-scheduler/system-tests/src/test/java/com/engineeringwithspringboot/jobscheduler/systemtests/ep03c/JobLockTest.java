package com.engineeringwithspringboot.jobscheduler.systemtests.ep03c;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Api;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Deaths;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Gate;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Queue;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/** The lock of episode 3c, where "at least once" gets in its way. */
class JobLockTest extends SystemTest {

    private final Deaths workers = new Deaths();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.bean(Service.WORKER, workers).set(Service.WORKER, "worker.visibility-timeout", "2s");
    }

    /** The run was handed over twice (episode 5). The second message must neither start it again nor end its lock. */
    @Test
    void aSecondMessageOfTheSameRunLeavesTheFirstAlone() {
        var gate = new Gate();
        var once = new AtomicBoolean();
        workers.beforeCalling((run, attempt) -> {
            if (run.jobId().equals("job-1") && once.compareAndSet(false, true)) {
                gate.pass();
            }
        });
        try {
            send("job-1", 1);
            gate.awaitArrival();
            send("job-1", 1);
            eventually("messages: the one being worked on", this::messages, 1);
            send("job-1", 2);
            eventually("messages: the one being worked on", this::messages, 1);
            assertThat(started(run -> run.jobId().equals("job-1"))).as("runs started meanwhile").isEqualTo(1);
        } finally {
            gate.open();
        }
        eventually("messages", this::messages, 0);
        send("job-1", 3);
        eventually("the next run", () -> started(run -> run.runId().equals("job-1@3")), 1L);
    }

    /** Its worker died, and before it could be tried again another run of the job began. It ran, so it wasn't skipped. */
    @Test
    void aRunThatLosesItsLockHasFailed() {
        var once = new AtomicBoolean();
        workers.beforeCalling((run, attempt) -> {
            if (run.userId().equals("ada") && once.compareAndSet(false, true)) {
                lockForAnother(run.jobId());
                throw new Deaths.Died();
            }
        });
        api.create("ada", "build-report", "job", Map.of("cron", "*/3 * * * * *", "overlap", "skip"));
        eventually("a failed run", () -> api.runs("ada", "status=FAILED").runs().size(), 1);
        assertThat(api.runs("ada", "status=FAILED").runs()).extracting(Api.Run::attempt).containsExactly(2);
        assertThat(api.runs("ada", "status=FAILED").runs().getFirst().error()).contains("another run");
    }

    private void send(String job, int number) {
        Queue.send(system.queue("runs-fast"), """
                {"runId":"%s@%d","jobId":"%s","userId":"bob","task":"send-email","parameters":"{}","due":"%s",
                 "overlap":"SKIP"}""".formatted(job, number, job, Instant.now()));
    }

    private int messages() {
        // Only this test's: the other one's job is in the queue for slow tasks.
        return Queue.messages(system.queue("runs-fast"));
    }

    private long started(Predicate<RunMessage> which) {
        return workers.started().stream().filter(which).count();
    }

    private void lockForAnother(String job) {
        system.bean(Node.WORKER, DynamoDbClient.class).putItem(b -> b.tableName("job-locks").item(Map.of(
                "job_id", AttributeValue.fromS(job), "run_id", AttributeValue.fromS(job + "@another"),
                "message_id", AttributeValue.fromS("another"), "attempt", AttributeValue.fromN("1"), "lease_until", AttributeValue.fromN(
                        Long.toString(Instant.now().plus(Duration.ofMinutes(5)).toEpochMilli())))));
    }
}
