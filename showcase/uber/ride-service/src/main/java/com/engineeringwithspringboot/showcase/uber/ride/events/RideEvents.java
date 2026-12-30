package com.engineeringwithspringboot.showcase.uber.ride.events;

import com.engineeringwithspringboot.showcase.uber.ride.RideProperties;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * What the other services hear (contracts/events.md), written in the transaction that made it true ({@link Outbox}).
 * matching-service gets the requests, the answers and the ends of searches; location-service who is on a ride.
 */
@Component
public class RideEvents {

    record Request(UUID rideId, double lat, double lng, Instant matchBy) {
    }

    /** {@code type}: DECLINED, MATCHED, CANCELLED, NO_DRIVERS. With the offer that this ended and whose it was, if one was open. */
    record Update(String type, UUID rideId, UUID offerId, String driverId) {
    }

    /** How things stand, not what changed: a copy keeps the highest version. */
    record DriverState(String driverId, boolean busy, long version) {
    }

    private final Outbox outbox;
    private final RideProperties.Topics topics;

    RideEvents(Outbox outbox, RideProperties properties) {
        this.outbox = outbox;
        this.topics = properties.topics();
    }

    public void requested(UUID rideId, double lat, double lng, Instant matchBy) {
        outbox.add(topics.requests(), rideId.toString(), new Request(rideId, lat, lng, matchBy));
    }

    public void declined(UUID rideId, UUID offerId, String driverId) {
        update("DECLINED", rideId, offerId, driverId);
    }

    public void matched(UUID rideId, UUID offerId, String driverId) {
        update("MATCHED", rideId, offerId, driverId);
    }

    /** The search was cancelled; the offer that was open, or nulls. */
    public void cancelled(UUID rideId, UUID offerId, String driverId) {
        update("CANCELLED", rideId, offerId, driverId);
    }

    public void nobodyFound(UUID rideId) {
        update("NO_DRIVERS", rideId, null, null);
    }

    public void driver(String driverId, boolean busy, long version) {
        outbox.add(topics.drivers(), driverId, new DriverState(driverId, busy, version));
    }

    private void update(String type, UUID rideId, UUID offerId, String driverId) {
        outbox.add(topics.updates(), rideId.toString(), new Update(type, rideId, offerId, driverId));
    }
}
