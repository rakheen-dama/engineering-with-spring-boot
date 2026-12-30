package com.engineeringwithspringboot.uber.ride.assign;

import com.engineeringwithspringboot.uber.ride.domain.Drivers;
import com.engineeringwithspringboot.uber.ride.domain.RideEvents;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * ❌ The lock was taken before the driver was asked, so whoever answers must be the one who holds it: write the answer
 * down. But the lock ended after ten seconds, and the driver's yes was on its way for eleven.
 */
public class TrustLockAssignment implements Assignment {

    private final JdbcClient db;
    private final Drivers drivers;
    private final RideEvents events;

    public TrustLockAssignment(JdbcClient db, Drivers drivers, RideEvents events) {
        this.db = db;
        this.drivers = drivers;
        this.events = events;
    }

    @Override
    @Transactional
    public void accept(UUID rideId, UUID offerId, String driverId) {
        db.sql("UPDATE rides SET status = 'MATCHED', driver_id = ?, closed_at = clock_timestamp() WHERE id = ?")
                .params(driverId, rideId).update();
        db.sql("UPDATE offers SET outcome = 'ACCEPTED', answered_at = clock_timestamp() WHERE id = ?")
                .param(offerId).update();
        drivers.overwrite(driverId, rideId);
        events.matched(rideId, offerId, driverId);
    }

    @Override
    @Transactional
    public void cancel(UUID rideId) {
        db.sql("UPDATE rides SET status = 'CANCELLED', closed_at = clock_timestamp() WHERE id = ?")
                .param(rideId).update();
        events.cancelled(rideId, null, null);
    }
}
