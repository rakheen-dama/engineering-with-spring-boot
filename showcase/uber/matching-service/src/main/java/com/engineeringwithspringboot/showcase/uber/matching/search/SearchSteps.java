package com.engineeringwithspringboot.showcase.uber.matching.search;

import io.temporal.activity.ActivityInterface;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** What a search does outside. Each may run more than once: ids make that harmless (contracts/matching.md, "The steps outside"). */
@ActivityInterface
public interface SearchSteps {

    Found nearby(RideRequest ride, int radiusMetres, int limit);

    /** Adds the rider to the batch of their region, and starts one if none is open. */
    void joinBatch(String region, Duration window, Rider rider);

    /** Has ride-service make the offer, and tells the driver's phone. */
    OfferAnswer offer(UUID rideId, UUID offerId, String driverId, FoundBy search);

    OfferState withdraw(UUID rideId, UUID offerId);

    void giveUp(UUID rideId);

    /** A driver for each of these riders, or null; none of the {@code justChosen}. */
    List<String> pair(List<Rider> riders, List<String> justChosen);
}
