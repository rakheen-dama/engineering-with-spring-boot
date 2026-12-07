package com.engineeringwithspringboot.longrunningtasks.overload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import java.time.Duration;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * Episode 8, Slack's requirement: the same burst as episode 6, but now nothing may be refused.
 * Every export is accepted, Redis never runs out of memory (it never holds more than the
 * relay's window of 100), and every job runs exactly once after the workers recover.
 */
public abstract class BurstContractTest extends OverloadSupport {

    static final long WINDOW = 100; // longtasks.buffered.window in the tests

    @Test
    void aBurstWhileWorkersStall_isAbsorbed_andEveryJobRunsOnce() throws Exception {
        var result = burst(Duration.ofSeconds(90));
        System.out.printf("[%s] accepted %d, refused %d, errors %d, most waiting in Redis %d, Redis OOM refusals %d%n",
                strategyKey(), result.accepted().size(), result.rejected(), result.errors().size(),
                result.maxWaiting(), result.oomErrors());

        var soft = new SoftAssertions();
        soft.assertThat(result.errors()).as("submissions that failed").isEmpty();
        soft.assertThat(result.rejected()).as("submissions refused").isZero();
        soft.assertThat(result.oomErrors()).as("commands Redis refused because it was out of memory").isZero();
        soft.assertThat(result.maxWaiting()).as("most ids waiting in Redis at once").isLessThanOrEqualTo(WINDOW);
        soft.assertThat(result.drained()).as("every job completed within 90 s of the workers recovering").isTrue();
        soft.assertThat(renders(result.account())).as("renders started").isEqualTo(BURST);
        soft.assertAll();
    }

    /** The relay pushes an id to Redis and dies before committing the Kafka offset: the id arrives twice. */
    @Test
    void aRelayThatDiesBeforeCommitting_causesNoDoubleWork() {
        long account = newAccount();
        failures.crashRelayAfterPush(1);

        long job = submit(ExportRequest.of(account, 4));

        // The record is delivered again after the crash, so the id reaches Redis a second time.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(failures.relayPushes(job)).as("times the relay pushed the job's id").isEqualTo(2));
        // The second copy is taken and dropped: nothing waits or is held any more.
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(queue.depth(strategyKey(), Pipeline.DEFAULT_QUEUE) + queue.inflight(strategyKey(), Pipeline.DEFAULT_QUEUE))
                        .as("ids left in Redis").isZero());
        awaitStatus(job, Job.Status.COMPLETED, Duration.ofSeconds(5));
        assertThat(attempts(job)).as("renders started").isEqualTo(1);
        assertThat(notifications(account)).as("'export ready' notifications").isEqualTo(1);
    }
}
