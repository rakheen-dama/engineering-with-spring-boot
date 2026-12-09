package com.engineeringwithspringboot.temporal.address;

import static io.temporal.api.enums.v1.EventType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import com.engineeringwithspringboot.temporal.TemporalReports;
import io.temporal.api.enums.v1.EventType;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 6: asking a running workflow for a change, and getting a real answer back. */
@TemporalIntegrationTest
abstract class AddressChangeContractTest {

    static final List<EventType> CHANGE_EVENTS = List.of(EVENT_TYPE_WORKFLOW_EXECUTION_SIGNALED,
            EVENT_TYPE_WORKFLOW_EXECUTION_UPDATE_ACCEPTED, EVENT_TYPE_WORKFLOW_EXECUTION_UPDATE_COMPLETED);

    @Autowired Map<String, ShipmentStrategy> strategies;
    @Autowired TemporalReports reports;
    @Autowired WorkflowClient client;
    @Autowired JdbcClient jdbc;

    abstract String strategy();

    ShipmentStrategy shipments() {
        return strategies.get(strategy());
    }

    @Test
    void aChangeBeforeDispatchIsWhereTheParcelGoes() throws Exception {
        var orderId = UUID.randomUUID().toString();
        var workflowId = shipments().ship(orderId, "1 Old Road");

        assertThat(shipments().changeAddress(orderId, "2 New Street")).isEqualTo(new AddressChange.Accepted("2 New Street"));
        shipments().dispatched(orderId);
        await().atMost(Duration.ofSeconds(10)).until(() -> shippedTo(orderId) != null);
        shipments().delivered(orderId);
        client.newUntypedWorkflowStub(workflowId).getResult(10, TimeUnit.SECONDS, Void.class);

        assertThat(shippedTo(orderId)).isEqualTo("2 New Street");
    }

    @Test
    void aChangeAfterDispatchIsRefusedToTheCallerAndLeavesNoTrace() throws Exception {
        var orderId = UUID.randomUUID().toString();
        var workflowId = shipments().ship(orderId, "1 Old Road");
        shipments().dispatched(orderId);
        await().atMost(Duration.ofSeconds(10)).until(() -> shippedTo(orderId) != null);
        var changesBefore = changeEvents(workflowId);

        var change = shipments().changeAddress(orderId, "2 New Street");

        assertThat(change).as("what the customer is told").isEqualTo(new AddressChange.Rejected("already dispatched to 1 Old Road"));
        assertThat(changeEvents(workflowId)).as("change requests recorded in the history").isEqualTo(changesBefore);
        shipments().delivered(orderId);
        client.newUntypedWorkflowStub(workflowId).getResult(10, TimeUnit.SECONDS, Void.class);
        assertThat(shippedTo(orderId)).isEqualTo("1 Old Road");
    }

    private long changeEvents(String workflowId) {
        return reports.history(workflowId).stream()
                .filter(e -> CHANGE_EVENTS.contains(e.getEventType()))
                .filter(e -> e.getEventType() != EVENT_TYPE_WORKFLOW_EXECUTION_SIGNALED
                        || e.getWorkflowExecutionSignaledEventAttributes().getSignalName().equals("changeAddress"))
                .count();
    }

    private String shippedTo(String orderId) {
        return jdbc.sql("SELECT address FROM shipments WHERE order_id = ?").param(orderId).query(String.class).optional().orElse(null);
    }
}
