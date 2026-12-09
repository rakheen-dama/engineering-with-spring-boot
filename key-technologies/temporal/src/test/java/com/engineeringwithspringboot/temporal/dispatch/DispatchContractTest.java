package com.engineeringwithspringboot.temporal.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import com.engineeringwithspringboot.temporal.TemporalReports;
import com.engineeringwithspringboot.temporal.TemporalStore;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 9: Uber-style dispatch, and where Temporal keeps each ride's state. */
@TemporalIntegrationTest
abstract class DispatchContractTest {

    static final int RIDES = 16;
    /** A ride's whole history (two offers at most here) is about 25 events. It must not grow with the city's traffic. */
    static final int HISTORY_BUDGET = 60;

    @Autowired Map<String, DispatchStrategy> strategies;
    @Autowired TemporalReports reports;
    @Autowired TemporalStore store;
    @Autowired WorkflowClient client;
    @Autowired JdbcClient jdbc;

    private final String city = "city-" + UUID.randomUUID();

    abstract String strategy();

    DispatchStrategy dispatch() {
        return strategies.get(strategy());
    }

    @AfterEach
    void stopTheCity() {
        var dispatcher = "dispatcher-" + city;
        try {
            if (reports.describe(dispatcher).getWorkflowExecutionInfo().getStatus() == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING) {
                client.newUntypedWorkflowStub(dispatcher).terminate("test done");
            }
        } catch (io.grpc.StatusRuntimeException notStarted) {
            // ride-per-workflow: there is no city dispatcher
        }
    }

    @Test
    void theRideGoesToTheFirstDriverWhoAcceptsInTime() throws Exception {
        var rideId = UUID.randomUUID().toString();
        // d1 declines, d2 never answers (its offer times out), d3 accepts.
        try (var _ = new Drivers(jdbc, dispatch(), city, (ride, driver) -> switch (driver) {
            case "d1" -> Optional.of(false);
            case "d3" -> Optional.of(true);
            default -> Optional.empty();
        })) {
            dispatch().request(new RideRequest(rideId, city, List.of("d1", "d2", "d3"), Duration.ofSeconds(1)));
            await().atMost(Duration.ofSeconds(20)).until(() -> ride(rideId) != null);
        }
        assertThat(ride(rideId)).isEqualTo("ASSIGNED d3");
        assertThat(dispatch().respond(city, new DriverAnswer(rideId, "d2", true)))
                .as("a late accept from d2, whose offer timed out").isFalse();
    }

    @Test
    void eachRideHasItsOwnShortHistoryOnItsOwnShard() throws Exception {
        var rideIds = IntStream.range(0, RIDES).mapToObj(i -> UUID.randomUUID().toString()).toList();
        try (var _ = new Drivers(jdbc, dispatch(), city, (ride, driver) -> Optional.of(true))) {
            for (var rideId : rideIds) dispatch().request(new RideRequest(rideId, city, List.of("d-" + rideId), Duration.ofSeconds(10)));
            await().atMost(Duration.ofSeconds(60)).until(() -> rideIds.stream().allMatch(id -> ride(id) != null));
        }
        var workflows = rideIds.stream().map(id -> dispatch().workflowId(city, id)).distinct().toList();

        // From Temporal's own `executions` table: which of the 16 history shards owns each ride's state.
        assertThat(workflows.stream().map(store::shardOf).distinct().count())
                .as("history shards holding %d rides (of %d in the cluster)", RIDES, store.shardCount())
                .isGreaterThanOrEqualTo(4);
        assertThat(workflows).allSatisfy(id ->
                assertThat(reports.describe(id).getWorkflowExecutionInfo().getHistoryLength())
                        .as("events in %s's history", id).isLessThanOrEqualTo(HISTORY_BUDGET));
    }

    private String ride(String rideId) {
        return jdbc.sql("SELECT status || coalesce(' ' || driver_id, '') FROM rides WHERE ride_id = ?")
                .param(rideId).query(String.class).optional().orElse(null);
    }
}
