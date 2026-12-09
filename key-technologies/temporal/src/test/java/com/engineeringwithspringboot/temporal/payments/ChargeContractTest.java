package com.engineeringwithspringboot.temporal.payments;

import static io.temporal.api.enums.v1.EventType.EVENT_TYPE_ACTIVITY_TASK_STARTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import com.engineeringwithspringboot.temporal.TemporalReports;
import com.engineeringwithspringboot.temporal.TestHooks.StallFirstCharge;
import io.temporal.client.WorkflowClient;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 3: Temporal runs an activity at least once, so the activity must make a repeat harmless. */
@TemporalIntegrationTest
abstract class ChargeContractTest {

    @Autowired Map<String, ChargeStrategy> strategies;
    @Autowired TemporalReports reports;
    @Autowired WorkflowClient client;
    @Autowired StallFirstCharge stall;
    @Autowired JdbcClient jdbc;

    abstract String strategy();

    @Test
    void aRetriedChargeTakesTheMoneyOnce() throws Exception {
        var orderId = UUID.randomUUID().toString();
        stall.arm(orderId);

        var workflowId = strategies.get(strategy()).pay(orderId, 4_999);
        client.newUntypedWorkflowStub(workflowId).getResult(30, TimeUnit.SECONDS, Void.class);

        // Temporal's side: the history keeps only the last attempt's started event, and it says 2.
        var started = reports.events(workflowId, EVENT_TYPE_ACTIVITY_TASK_STARTED);
        assertThat(started).singleElement()
                .extracting(e -> e.getActivityTaskStartedEventAttributes().getAttempt()).isEqualTo(2);
        // Our side: one payment, however many attempts.
        assertThat(jdbc.sql("SELECT count(*) FROM payments WHERE order_id = ?").param(orderId).query(Integer.class).single())
                .as("payments taken for one order").isEqualTo(1);
    }
}
