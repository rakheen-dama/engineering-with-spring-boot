package com.engineeringwithspringboot.uber.ride.assign;

import com.engineeringwithspringboot.uber.ride.domain.Drivers;
import com.engineeringwithspringboot.uber.ride.domain.NotFound;
import com.engineeringwithspringboot.uber.ride.domain.Refused;
import com.engineeringwithspringboot.uber.ride.domain.RideEvents;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database has the last word, in one transaction: the ride is still looking, the offer is still open, and the
 * driver isn't on another ride. Any lock before this only saves people from being asked for nothing; it can end early
 * or get lost without anybody being booked twice. Whoever comes second is told.
 */
public class ConditionalAssignment implements Assignment {

    private record OfferRow(String outcome, boolean over) {
    }

    private final JdbcClient db;
    private final Drivers drivers;
    private final RideEvents events;

    public ConditionalAssignment(JdbcClient db, Drivers drivers, RideEvents events) {
        this.db = db;
        this.drivers = drivers;
        this.events = events;
    }

    @Override
    @Transactional
    public void accept(UUID rideId, UUID offerId, String driverId) {
        var status = lock(rideId);
        var offer = db.sql("SELECT outcome, expires_at <= clock_timestamp() AS over FROM offers WHERE id = ?")
                .param(offerId).query(OfferRow.class).single();
        if ("ACCEPTED".equals(offer.outcome())) {
            return;                                  // the same yes again: its answer got lost
        }
        if (!status.equals("MATCHING")) {
            throw new Refused("RIDE_CLOSED", "the ride is " + status);
        }
        if (offer.outcome() != null || offer.over()) {
            throw new Refused("OFFER_OVER", "the offer has ended");
        }
        if (!drivers.take(driverId, rideId)) {
            throw new Refused("DRIVER_BUSY", "you are on another ride");
        }
        db.sql("UPDATE rides SET status = 'MATCHED', driver_id = ?, closed_at = clock_timestamp() WHERE id = ?")
                .params(driverId, rideId).update();
        db.sql("UPDATE offers SET outcome = 'ACCEPTED', answered_at = clock_timestamp() WHERE id = ?")
                .param(offerId).update();
        events.matched(rideId, offerId, driverId);
    }

    @Override
    @Transactional
    public void cancel(UUID rideId) {
        var status = lock(rideId);
        if (status.equals("CANCELLED")) {
            return;
        }
        if (!status.equals("MATCHING")) {
            throw new Refused("RIDE_CLOSED", "the ride is " + status);
        }
        db.sql("UPDATE rides SET status = 'CANCELLED', closed_at = clock_timestamp() WHERE id = ?")
                .param(rideId).update();
        // The driver who is looking at the offer is free at once, not when the window ends.
        record Open(UUID id, String driverId) {
        }
        var offers = db.sql("""
                        UPDATE offers SET outcome = 'WITHDRAWN', answered_at = clock_timestamp()
                        WHERE ride_id = ? AND outcome IS NULL AND expires_at > clock_timestamp()
                        RETURNING id, driver_id""").param(rideId).query(Open.class).list();
        for (var open : offers) {
            drivers.release(open.id(), open.driverId());
            events.cancelled(rideId, open.id(), open.driverId());
        }
        if (offers.isEmpty()) {
            events.cancelled(rideId, null, null);
        }
    }

    private String lock(UUID rideId) {
        return db.sql("SELECT status FROM rides WHERE id = ? FOR UPDATE").param(rideId).query(String.class).optional()
                .orElseThrow(() -> new NotFound("ride"));
    }
}
