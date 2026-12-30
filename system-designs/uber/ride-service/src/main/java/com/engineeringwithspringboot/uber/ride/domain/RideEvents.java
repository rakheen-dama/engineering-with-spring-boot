package com.engineeringwithspringboot.uber.ride.domain;

import com.engineeringwithspringboot.uber.ride.RideProperties;
import com.engineeringwithspringboot.uber.ride.publish.Outbox;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * What the other services hear, written in the transaction that made it true (publish.Outbox). matching-service gets
 * the answers and the ends of searches; location-service who is on a ride.
 */
@Component
public class RideEvents {

    /** {@code type}: DECLINED, MATCHED, CANCELLED. The offer it ended, and its driver, if one was open. */
    record RideUpdate(String type, UUID rideId, UUID offerId, String driverId) {
    }

    /** The state, not the change: a copy keeps the highest version per driver. */
    record DriverState(String driverId, boolean busy, long version) {
    }

    private final Outbox outbox;
    private final RideProperties.Topics topics;

    RideEvents(Outbox outbox, RideProperties properties) {
        this.outbox = outbox;
        this.topics = properties.topics();
    }

    public void declined(UUID rideId, UUID offerId, String driverId) {
        update("DECLINED", rideId, offerId, driverId);
    }

    public void matched(UUID rideId, UUID offerId, String driverId) {
        update("MATCHED", rideId, offerId, driverId);
    }

    public void cancelled(UUID rideId, UUID openOfferId, String driverId) {
        update("CANCELLED", rideId, openOfferId, driverId);
    }

    public void driver(String driverId, boolean busy, long version) {
        outbox.add(topics.drivers(), driverId, new DriverState(driverId, busy, version));
    }

    private void update(String type, UUID rideId, UUID offerId, String driverId) {
        outbox.add(topics.updates(), rideId.toString(), new RideUpdate(type, rideId, offerId, driverId));
    }
}
