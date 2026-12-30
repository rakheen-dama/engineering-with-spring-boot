package com.engineeringwithspringboot.uber.ride.domain;

import com.engineeringwithspringboot.uber.ride.assign.Assignment;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Putting a ride to a driver, and the driver's answer. Every change locks the ride's row first and the driver's
 * second, so none of them can deadlock.
 */
@Service
public class Offers {

    /** How the driver is kept from getting a second offer (episode 5): NONE when matching-service holds a lock. */
    public enum Hold { NONE, STATUS, LEASE }

    public record Offer(UUID offerId, UUID rideId, String driverId, OffsetDateTime expiresAt) {
    }

    /** {@code outcome}: null while the driver is thinking, ACCEPTED, DECLINED, WITHDRAWN, or EXPIRED. */
    public record OfferState(UUID offerId, String outcome) {
    }

    private final JdbcClient db;
    private final Rides rides;
    private final Drivers drivers;
    private final Assignment assignment;
    private final RideEvents events;
    private final AtomicLong refused = new AtomicLong();

    Offers(JdbcClient db, Rides rides, Drivers drivers, Assignment assignment, RideEvents events) {
        this.db = db;
        this.rides = rides;
        this.drivers = drivers;
        this.assignment = assignment;
        this.events = events;
    }

    /** Asked again with the same offerId (its answer got lost), it says the same. */
    @Transactional
    public Offer make(UUID rideId, UUID offerId, String driverId, Duration window, Hold hold) {
        var status = rides.lock(rideId);
        var before = db.sql("SELECT expires_at FROM offers WHERE id = ?").param(offerId)
                .query(OffsetDateTime.class).optional();
        if (before.isPresent()) {
            return new Offer(offerId, rideId, driverId, before.get());
        }
        if (!status.equals("MATCHING")) {
            throw new Refused("RIDE_CLOSED", "the ride is " + status);
        }
        var held = switch (hold) {
            case LEASE -> drivers.lease(driverId, offerId, window);
            case STATUS -> drivers.mark(driverId, offerId, window);
            case NONE -> drivers.unlessRiding(driverId, window);
        };
        if (held.isEmpty()) {
            refused.incrementAndGet();
            throw new Refused("DRIVER_BUSY", "the driver has another offer or is on a ride");
        }
        db.sql("INSERT INTO offers (id, ride_id, driver_id, offered_at, expires_at) VALUES (?, ?, ?, ?, ?)")
                .params(offerId, rideId, driverId, held.get().from(), held.get().until()).update();
        return new Offer(offerId, rideId, driverId, held.get().until());
    }

    public void accept(UUID rideId, UUID offerId, String driverId) {
        belongs(rideId, offerId, driverId);
        try {
            assignment.accept(rideId, offerId, driverId);
        } catch (Refused e) {
            drivers.release(offerId, driverId);          // too late, but there is somebody: they can be asked again
            throw e;
        }
    }

    @Transactional
    public void decline(UUID rideId, UUID offerId, String driverId) {
        belongs(rideId, offerId, driverId);
        rides.lock(rideId);
        int first = db.sql("""
                        UPDATE offers SET outcome = 'DECLINED', answered_at = clock_timestamp()
                        WHERE id = ? AND outcome IS NULL""")
                .param(offerId).update();
        if (first == 1) {
            drivers.release(offerId, driverId);
            events.declined(rideId, offerId, driverId);
        }
    }

    /** The timer of episode 5's {@code status} ❌ calls this, if its instance still lives. */
    @Transactional
    public void release(UUID offerId) {
        db.sql("SELECT driver_id FROM offers WHERE id = ?").param(offerId).query(String.class).optional()
                .ifPresent(driver -> drivers.release(offerId, driver));
    }

    public OfferState state(UUID offerId) {
        return db.sql("""
                        SELECT id AS offer_id, CASE WHEN outcome IS NULL AND expires_at <= clock_timestamp() THEN 'EXPIRED'
                                                    ELSE outcome END AS outcome
                        FROM offers WHERE id = ?""")
                .param(offerId).query(OfferState.class).optional().orElseThrow(() -> new NotFound("offer"));
    }

    /** Offers refused because the driver was taken, since this instance started (episode 8 counts them). */
    public long refused() {
        return refused.get();
    }

    private void belongs(UUID rideId, UUID offerId, String driverId) {
        if (db.sql("SELECT 1 FROM offers WHERE id = ? AND ride_id = ? AND driver_id = ?")
                .params(offerId, rideId, driverId).query(Integer.class).optional().isEmpty()) {
            throw new NotFound("offer");
        }
    }
}
