package com.engineeringwithspringboot.temporal.sticky;

import static io.temporal.api.enums.v1.EventType.EVENT_TYPE_WORKFLOW_TASK_SCHEDULED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8: sticky execution. The history records where each workflow task was sent; only the
 * SDK knows whether the worker still had the run's state when the task arrived.
 */
@TemporalIntegrationTest
abstract class WorkflowCacheContractTest {

    static final int WORKFLOWS = 6;
    static final int STEPS = 10;

    @Autowired Map<String, CacheStrategy> strategies;

    abstract String strategy();

    @Test
    void everyWorkflowTaskAfterTheFirstIsServedFromTheWorkersCache() throws Exception {
        var strategy = strategies.get(strategy());
        var before = strategy.counters().get(SdkCounters.CACHE_MISS);
        var ids = new ArrayList<String>();
        for (int i = 0; i < WORKFLOWS; i++) ids.add(strategy.start(UUID.randomUUID().toString(), STEPS));
        for (var id : ids) strategy.client().newUntypedWorkflowStub(id).getResult(60, TimeUnit.SECONDS, Integer.class);

        // The server's view: after the first task, every task went to this worker's sticky queue.
        for (var id : ids) {
            var kinds = strategy.client().fetchHistory(id).getEvents().stream()
                    .filter(e -> e.getEventType() == EVENT_TYPE_WORKFLOW_TASK_SCHEDULED)
                    .map(e -> e.getWorkflowTaskScheduledEventAttributes().getTaskQueue().getKind().name())
                    .skip(1).toList();
            assertThat(kinds).containsOnly("TASK_QUEUE_KIND_STICKY");
        }
        // The SDK's view: did the worker still hold the run when its task arrived? (reported every 100 ms)
        await().pollDelay(Duration.ofMillis(300)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(strategy.counters().get(SdkCounters.CACHE_MISS) - before)
                        .as("sticky tasks whose run had been evicted, so the whole history was fetched and replayed (%s)",
                                strategy.counters().snapshot())
                        .isZero());
    }
}
