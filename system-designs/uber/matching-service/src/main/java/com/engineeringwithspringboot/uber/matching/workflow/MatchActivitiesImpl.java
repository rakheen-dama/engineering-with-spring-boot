package com.engineeringwithspringboot.uber.matching.workflow;

import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.step.Candidate;
import com.engineeringwithspringboot.uber.matching.step.LocationClient.Found;
import com.engineeringwithspringboot.uber.matching.step.Steps;
import com.engineeringwithspringboot.uber.matching.step.Steps.OfferResult;
import io.temporal.activity.Activity;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

class MatchActivitiesImpl implements MatchActivities {

    /** The most drivers location-service returns. */
    private static final int LIMIT = 1_000;

    private final Steps steps;
    private final WorkflowClient client;
    private final String taskQueue;

    MatchActivitiesImpl(Steps steps, WorkflowClient client, String taskQueue) {
        this.steps = steps;
        this.client = client;
        this.taskQueue = taskQueue;
    }

    @Override
    public Found nearby(RideRequest ride, int radiusMetres, int limit) {
        return steps.nearby(ride, radiusMetres, limit);
    }

    @Override
    public OfferResult offer(RideRequest ride, UUID offerId, String driverId, long windowMillis) {
        return steps.offer(ride, offerId, driverId, windowMillis);
    }

    @Override
    public void giveUp(UUID rideId) {
        steps.giveUp(rideId);
    }

    /** One open workflow per id: whichever rider comes first starts the batch, the others find it. */
    @Override
    public void joinBatch(String region, long windowMillis, BatchWorkflow.Rider rider) {
        var batch = client.newWorkflowStub(BatchWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(taskQueue).setWorkflowId(taskQueue + "-batch-" + region).build());
        var request = client.newSignalWithStartRequest();
        request.add(batch::run, taskQueue, windowMillis, List.<BatchWorkflow.Rider>of());
        request.add(batch::join, rider);
        client.signalWithStart(request);
    }

    /**
     * People in a crowd have the same nearest drivers. So each of them needs as many to choose from as there are riders:
     * whatever the others get, somebody is left. Drivers who are taken don't count, and more are asked for instead.
     */
    @Override
    public List<String> pair(List<BatchWorkflow.Rider> riders, List<String> justChosen) {
        for (int limit = 2 * riders.size() + justChosen.size() + 10; ; limit *= 2) {
            int most = Math.min(LIMIT, limit);
            var found = nearby(riders, most);
            var gone = new HashSet<>(steps.taken(found.stream().flatMap(List::stream).map(Candidate::driverId)
                    .collect(Collectors.toSet())));
            gone.addAll(justChosen);
            var candidates = new ArrayList<List<Candidate>>();
            boolean enough = true;
            for (int i = 0; i < riders.size(); i++) {
                var rider = riders.get(i);
                var free = found.get(i).stream().filter(c -> !gone.contains(c.driverId())
                        && !rider.passedOver().contains(c.driverId())).limit(riders.size()).toList();
                candidates.add(free);
                enough &= free.size() == riders.size() || found.get(i).size() < most;
            }
            if (enough || most == LIMIT) {
                return Pairing.choose(candidates);
            }
        }
    }

    private List<List<Candidate>> nearby(List<BatchWorkflow.Rider> riders, int limit) {
        try (var searches = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = riders.stream().map(rider -> searches.submit(
                    () -> steps.nearby(rider.ride(), rider.radiusMetres(), limit).drivers())).toList();
            var found = new ArrayList<List<Candidate>>();
            for (var answer : answers) {
                found.add(answer.get());
            }
            return found;
        } catch (ExecutionException | InterruptedException e) {
            throw Activity.wrap(e);
        }
    }
}
