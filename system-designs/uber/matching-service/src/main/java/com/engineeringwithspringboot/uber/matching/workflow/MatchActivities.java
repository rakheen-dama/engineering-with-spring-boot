package com.engineeringwithspringboot.uber.matching.workflow;

import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.step.LocationClient.Found;
import com.engineeringwithspringboot.uber.matching.step.Steps.OfferResult;
import io.temporal.activity.ActivityInterface;
import java.util.List;
import java.util.UUID;

/** The workflow's steps outside. Temporal may run one more than once; each carries ids that make that harmless. */
@ActivityInterface
public interface MatchActivities {

    Found nearby(RideRequest ride, int radiusMetres, int limit);

    OfferResult offer(RideRequest ride, UUID offerId, String driverId, long windowMillis);

    void giveUp(UUID rideId);

    /** Episode 11: adds the rider to the batch of their region, and starts one if none is open. */
    void joinBatch(String region, long windowMillis, BatchWorkflow.Rider rider);

    /** Episode 11: a driver for each of these riders, or null; none of the {@code justChosen}. */
    List<String> pair(List<BatchWorkflow.Rider> riders, List<String> justChosen);
}
