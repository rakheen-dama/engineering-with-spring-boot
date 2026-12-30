package com.engineeringwithspringboot.uber.matching.step;

import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.lock.OfferLock;
import com.engineeringwithspringboot.uber.matching.step.LocationClient.Found;
import com.engineeringwithspringboot.uber.matching.step.RideClient.OfferRefused;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** What a search does to the outside, whichever engine runs it. Each step can be repeated with the same ids. */
@Component
public class Steps {

    public enum OfferResult { OFFERED, DRIVER_BUSY, RIDE_CLOSED }

    private final LocationClient locations;
    private final RideClient rides;
    private final PushClient push;
    private final OfferLock lock;

    Steps(LocationClient locations, RideClient rides, PushClient push, OfferLock lock) {
        this.locations = locations;
        this.rides = rides;
        this.push = push;
        this.lock = lock;
    }

    public Found nearby(RideRequest ride, int radiusMetres, int limit) {
        return locations.nearby(ride.lat(), ride.lng(), radiusMetres, limit);
    }

    public OfferResult offer(RideRequest ride, UUID offerId, String driverId, long windowMillis) {
        if (!lock.acquire(driverId, offerId, windowMillis)) {
            return OfferResult.DRIVER_BUSY;
        }
        try {
            var offer = rides.offer(ride.rideId(), offerId, driverId, windowMillis, lock.hold());
            lock.offered(driverId, offerId, windowMillis);
            push.offer(driverId, offerId, ride, offer.expiresAt());
            return OfferResult.OFFERED;
        } catch (OfferRefused e) {
            lock.ended(driverId, offerId);
            return OfferResult.valueOf(e.reason);
        }
    }

    /** Which of these drivers can't be asked at this moment. */
    public Set<String> taken(Collection<String> driverIds) {
        return rides.taken(driverIds);
    }

    /** ACCEPTED, DECLINED, WITHDRAWN, EXPIRED, or null while the driver is thinking. */
    public String outcome(UUID offerId) {
        return rides.outcome(offerId);
    }

    public void giveUp(UUID rideId) {
        rides.giveUp(rideId);
    }
}
