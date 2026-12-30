package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.events.RideEvents;
import com.engineeringwithspringboot.showcase.uber.ride.support.Times;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The drivers' rows: who has an offer, until when, and who is on a ride. Always the second lock, after the ride's, and always in
 * the caller's transaction.
 */
@Component
class Drivers {

    /** Nothing in the row, or an offer that nobody answered, two minutes after its end. No row: not a driver. */
    private static final String FREE = """
            ride_id IS NULL AND (offer_until IS NULL OR offer_until + interval '2 minutes' <= this_moment())""";

    /** When the offer was made and when it ends. */
    record Held(Instant from, Instant until) {
    }

    private final JdbcClient db;
    private final RideEvents events;

    Drivers(JdbcClient db, RideEvents events) {
        this.db = db;
        this.events = events;
    }

    /** The driver's row until the end of the transaction. What is decided about it by the clock is decided after this. */
    void lock(String driverId) {
        db.sql("SELECT driver_id FROM drivers WHERE driver_id = ? FOR UPDATE").param(driverId).query(String.class).optional();
    }

    /**
     * The driver is this offer's, for ten seconds or until {@code matchBy}; nobody has to end that. Empty: not free. After
     * {@link #lock}, or the ten seconds begin before the row is theirs.
     */
    Optional<Held> lease(String driverId, UUID offerId, Instant matchBy) {
        return db.sql("""
                        UPDATE drivers SET offer_id = :offer, offer_until = LEAST(this_moment() + interval '10 seconds', :matchBy)
                        WHERE driver_id = :driver AND\s""" + FREE + " RETURNING this_moment() AS from_now, offer_until")
                .param("offer", offerId).param("matchBy", Times.parameter(matchBy)).param("driver", driverId)
                .query((row, n) -> new Held(Times.read(row, "from_now"), Times.read(row, "offer_until"))).optional();
    }

    /** Which of these {@link #lease} would refuse now. */
    List<String> taken(Collection<String> driverIds) {
        return db.sql("""
                        SELECT asked.id FROM unnest(:ids::text[]) AS asked(id)
                        WHERE NOT EXISTS (SELECT FROM drivers WHERE driver_id = asked.id AND\s""" + FREE + ")")
                .param("ids", driverIds.toArray(String[]::new)).query(String.class).list();
    }

    /** The driver can be asked again at once, if it is still this offer that they have. */
    void release(String driverId, UUID offerId) {
        db.sql("UPDATE drivers SET offer_id = NULL, offer_until = NULL WHERE driver_id = ? AND offer_id = ?").params(driverId, offerId)
                .update();
    }

    /** Puts the driver on the ride, unless they are on another one. */
    boolean take(String driverId, UUID rideId) {
        return tell(driverId, true, db.sql("""
                        UPDATE drivers SET ride_id = :ride, offer_id = NULL, offer_until = NULL, version = version + 1
                        WHERE driver_id = :driver AND ride_id IS NULL RETURNING version""")
                .param("ride", rideId).param("driver", driverId).query(Long.class).optional());
    }

    /** The ride is over. Said again it changes nothing: they may be on their next one. */
    void free(String driverId, UUID rideId) {
        tell(driverId, false, db.sql("UPDATE drivers SET ride_id = NULL, version = version + 1 WHERE driver_id = ? AND ride_id = ? RETURNING version")
                .params(driverId, rideId).query(Long.class).optional());
    }

    /** Ends a rest, never an open offer, and says once more how the driver stands, for a copy that has missed it. */
    void back(String driverId) {
        lock(driverId);
        db.sql("UPDATE drivers SET offer_id = NULL, offer_until = NULL WHERE driver_id = ? AND offer_until <= this_moment()").param(driverId)
                .update();
        db.sql("SELECT ride_id IS NOT NULL AS busy, version FROM drivers WHERE driver_id = ?").param(driverId)
                .query(row -> {
                    events.driver(driverId, row.getBoolean("busy"), row.getLong("version"));
                });
    }

    private boolean tell(String driverId, boolean busy, Optional<Long> version) {
        version.ifPresent(now -> events.driver(driverId, busy, now));
        return version.isPresent();
    }
}
