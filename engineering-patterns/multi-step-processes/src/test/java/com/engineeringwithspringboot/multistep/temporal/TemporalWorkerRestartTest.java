package com.engineeringwithspringboot.multistep.temporal;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import io.temporal.api.enums.v1.EventType;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7: kill the worker while an order is mid-flight and start a fresh one. The
 * new worker has nothing in memory; it rebuilds the workflow by replaying its history,
 * getting the recorded results for charge, reserve and label instead of running them again.
 *
 * <p>The order gets a pick deadline of minutes, not the tests' usual 4 s: this test is about replay, and with 4 s the
 * restart raced the deadline. When the "picked" signal and the fired timer reach a workflow task together,
 * {@code Workflow.await} reports a timeout (SDK 1.42 returns {@code !timer.isCompleted()}) and the order compensates,
 * which a starved CI runner did once (2026-12-14). Locally the restart window was 0.26-0.80 s over 48 rounds, idle and
 * with the CPU saturated; nothing bounds it on a shared runner.
 */
class TemporalWorkerRestartTest extends OrderContractSupport {

    @Autowired
    TemporalWorkers workers;

    @Autowired
    WorkflowClient temporal;

    @Autowired
    TemporalStrategy strategy;

    @Override
    protected String strategy() {
        return "temporal";
    }

    @Test
    void aFreshWorkerReplaysTheHistoryAndCarriesOnWithoutRepeatingAnything() {
        var sku = newSku(5);
        long id = create(sku, 2, 4_999, true);
        strategy.start(id, Duration.ofMinutes(10));
        awaitStatus(id, OrderStatus.AWAITING_PICK);

        workers.stop();      // the process dies mid-workflow
        workers.start();     // a new one starts with an empty cache

        orders.picked(id);

        var facts = awaitStatus(id, OrderStatus.COMPLETED);
        assertThat(facts.charges()).as("charges").isEqualTo(1);
        assertThat(facts.reservations()).as("reservations").isEqualTo(1);
        assertThat(facts.labels()).as("labels").isEqualTo(1);
        assertThat(facts.confirmations()).as("confirmation emails").isEqualTo(1);
        assertThat(audit.stock(sku)).isEqualTo(3);

        // The fakes are idempotent, so one charge alone doesn't prove replay skipped it.
        // The history does: re-running charge after the restart would schedule it again.
        assertThat(scheduled(id, "Charge")).as("charge activities scheduled").isEqualTo(1);
        assertThat(scheduled(id, "Reserve")).as("reserve activities scheduled").isEqualTo(1);
        assertThat(scheduled(id, "CreateLabel")).as("label activities scheduled").isEqualTo(1);
    }

    private long scheduled(long orderId, String activityType) {
        return temporal.fetchHistory("order-" + orderId).getEvents().stream()
                .filter(e -> e.getEventType() == EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED)
                .filter(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName().equals(activityType))
                .count();
    }
}
