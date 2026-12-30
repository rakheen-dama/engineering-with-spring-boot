package com.engineeringwithspringboot.uber.matching.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.matching.MatchingProperties.Rules;
import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.step.Candidate;
import com.engineeringwithspringboot.uber.matching.step.LocationClient.Found;
import com.engineeringwithspringboot.uber.matching.step.Steps.OfferResult;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/** A batch that can't choose isn't a batch that has nobody: its riders go on with what they found themselves. */
class FailedPairingTest {

    private static final String QUEUE = "matching";

    private final List<String> asked = new CopyOnWriteArrayList<>();

    @Test
    void ridersFallBackToTheirOwnSearch() {
        try (var temporal = TestWorkflowEnvironment.newInstance()) {
            var client = temporal.getWorkflowClient();
            var worker = temporal.newWorker(QUEUE);
            worker.registerWorkflowImplementationTypes(MatchWorkflowImpl.class, BatchWorkflowImpl.class);
            worker.registerActivitiesImplementations(new NobodyCanPair(client));
            temporal.start();

            var ride = new RideRequest(UUID.randomUUID(), 0, 0,
                    Instant.ofEpochMilli(temporal.currentTimeMillis()).plusSeconds(60));
            client.newWorkflowStub(MatchWorkflow.class, WorkflowOptions.newBuilder().setTaskQueue(QUEUE)
                            .setWorkflowId(QUEUE + "-ride-" + ride.rideId()).build())
                    .match(ride, new Rules(10_000, 2_000, 1_000, 3_000, 10_000, 10, true, true));
        }
        assertThat(asked).as("who was asked").containsExactly("dee");
    }

    private final class NobodyCanPair implements MatchActivities {

        private final WorkflowClient client;

        NobodyCanPair(WorkflowClient client) {
            this.client = client;
        }

        @Override
        public Found nearby(RideRequest ride, int radiusMetres, int limit) {
            return new Found("region", List.of(new Candidate("dee", 100)));
        }

        @Override
        public OfferResult offer(RideRequest ride, UUID offerId, String driverId, long windowMillis) {
            asked.add(driverId);
            return OfferResult.OFFERED;                                     // and never an answer
        }

        @Override
        public void giveUp(UUID rideId) {
        }

        @Override
        public void joinBatch(String region, long windowMillis, BatchWorkflow.Rider rider) {
            new MatchActivitiesImpl(null, client, QUEUE).joinBatch(region, windowMillis, rider);
        }

        @Override
        public List<String> pair(List<BatchWorkflow.Rider> riders, List<String> justChosen) {
            throw new IllegalStateException("ride-service doesn't say who is taken (test)");
        }
    }
}
