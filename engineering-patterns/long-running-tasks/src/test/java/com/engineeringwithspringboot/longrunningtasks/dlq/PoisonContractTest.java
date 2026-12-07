package com.engineeringwithspringboot.longrunningtasks.dlq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.longrunningtasks.ExportContractSupport;
import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 4. Three jobs kill every worker that takes them (think: an input that crashes the
 * renderer), mixed in with thirty good jobs. The good jobs must all finish, and each poison
 * job must end in the dead-letter queue after exactly {@code max-attempts} (3) tries,
 * leaving nothing behind in Redis.
 */
public abstract class PoisonContractTest extends ExportContractSupport {

    static final int MAX_ATTEMPTS = 3;

    @Test
    void aJobThatKillsEveryWorker_isBuried_andTheRestStillRun() {
        long poisonAccount = newAccount();
        long goodAccount = newAccount();
        failures.crashWhileRendering(poisonAccount, 1, Integer.MAX_VALUE);

        var poison = new ArrayList<Long>();
        var good = new ArrayList<Long>();
        for (int i = 0; i < 3; i++) {
            poison.add(submit(ExportRequest.of(poisonAccount, 2)));
        }
        for (int i = 0; i < 30; i++) {
            good.add(submit(new ExportRequest(goodAccount, 2, 20)));
        }

        awaitAll(good, Job.Status.COMPLETED, Duration.ofSeconds(30));
        awaitAll(poison, Job.Status.DEAD, Duration.ofSeconds(15));
        assertThat(poison).as("attempts per poison job").allSatisfy(id -> assertThat(attempts(id)).isEqualTo(MAX_ATTEMPTS));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(queue.depth(strategyKey(), Pipeline.DEFAULT_QUEUE)).as("ids still waiting in Redis").isZero();
            assertThat(queue.inflight(strategyKey(), Pipeline.DEFAULT_QUEUE)).as("ids still held in Redis").isZero();
        });
    }

    private void awaitAll(List<Long> ids, Job.Status expected, Duration atMost) {
        await().atMost(atMost).pollInterval(Duration.ofMillis(100)).untilAsserted(() ->
                assertThat(ids.stream().map(this::status).toList())
                        .as("statuses (attempts so far: %s)", ids.stream().map(this::attempts).toList())
                        .containsOnly(expected));
    }
}
