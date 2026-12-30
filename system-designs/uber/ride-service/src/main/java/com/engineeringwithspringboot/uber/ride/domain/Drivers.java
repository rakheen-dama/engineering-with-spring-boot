package com.engineeringwithspringboot.uber.ride.domain;

import com.engineeringwithspringboot.uber.ride.RideProperties;
import com.engineeringwithspringboot.uber.ride.RideProperties.NoAnswer;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The drivers table: who holds an offer, until when, and who is on a ride. Always inside the caller's transaction. */
@Component
public class Drivers {

    /** When the offer was made and when it ends. */
    record Held(OffsetDateTime from, OffsetDateTime until) {
    }

    private final JdbcClient db;
    private final RideEvents events;
    private final long restMillis;

    Drivers(JdbcClient db, RideEvents events, RideProperties properties) {
        this.db = db;
        this.events = events;
        this.restMillis = properties.noAnswer() == NoAnswer.REST ? properties.rest().toMillis() : 0;
    }

    /**
     * Episode 5's {@code lease}: the driver is this offer's until the window ends. The row is free when nothing is in
     * it or when what is in it has run out, and that is decided here, by the database's clock, at the moment somebody
     * wants it. So nothing has to remember to release it: no timer, no cron job.
     *
     * <p>Episode 7b's {@code rest} needs nothing more. An answer empties the row, so an offer that is still in it after its
     * time is one that nobody answered: that driver is left alone for a while longer.
     */
    Optional<Held> lease(String driverId, UUID offerId, Duration window) {
        return hold(driverId, offerId, "clock_timestamp() + :window * interval '1 millisecond'", window);
    }

    /** Episode 5's {@code status} ❌: the driver is this offer's until somebody says otherwise ({@link #release}). */
    Optional<Held> mark(String driverId, UUID offerId, Duration window) {
        return hold(driverId, offerId, "'infinity'::timestamptz", window);
    }

    private Optional<Held> hold(String driverId, UUID offerId, String until, Duration window) {
        // Both times are taken after the row is ours: SET is evaluated after WHERE has found it free.
        return db.sql("""
                        INSERT INTO drivers AS d (driver_id, offer_id, offer_until) VALUES (:driver, :offer, %1$s)
                        ON CONFLICT (driver_id) DO UPDATE SET offer_id = :offer, offer_until = %1$s
                            WHERE d.ride_id IS NULL AND (d.offer_until IS NULL
                                OR d.offer_until + :rest * interval '1 millisecond' <= clock_timestamp())
                        RETURNING CASE WHEN isfinite(offer_until) THEN offer_until - :window * interval '1 millisecond'
                                       ELSE clock_timestamp() END AS "from",
                                  CASE WHEN isfinite(offer_until) THEN offer_until
                                       ELSE clock_timestamp() + :window * interval '1 millisecond' END AS until
                        """.formatted(until))
                .param("driver", driverId).param("offer", offerId).param("window", window.toMillis())
                .param("rest", restMillis).query(Held.class).optional();
    }

    /** The offer's lock is somebody else's business (episode 5's memory ❌ and redis-ttl): only look, take nothing. */
    Optional<Held> unlessRiding(String driverId, Duration window) {
        return db.sql("""
                        SELECT now AS "from", now + :window * interval '1 millisecond' AS until
                        FROM (SELECT clock_timestamp() AS now) t
                        WHERE NOT EXISTS (SELECT FROM drivers WHERE driver_id = :driver AND ride_id IS NOT NULL)""")
                .param("driver", driverId).param("window", window.toMillis())
                .query(Held.class).optional();
    }

    /** Which of these drivers can't be asked now: on a ride, looking at an offer, or resting (episode 11). */
    public List<String> taken(Collection<String> driverIds) {
        return db.sql("""
                        SELECT driver_id FROM drivers
                        WHERE driver_id = ANY(?) AND (ride_id IS NOT NULL
                            OR offer_until + ? * interval '1 millisecond' > clock_timestamp())""")
                .params(driverIds.toArray(String[]::new), restMillis).query(String.class).list();
    }

    public void release(UUID offerId, String driverId) {
        db.sql("UPDATE drivers SET offer_id = NULL, offer_until = NULL WHERE driver_id = :driver AND offer_id = :offer")
                .param("driver", driverId).param("offer", offerId).update();
    }

    /** Puts the driver on the ride unless they are on another one. */
    public boolean take(String driverId, UUID rideId) {
        return ride(driverId, rideId, "WHERE d.ride_id IS NULL");
    }

    /** Puts the driver on the ride, whatever they are doing (episode 5b's ❌). */
    public void overwrite(String driverId, UUID rideId) {
        ride(driverId, rideId, "");
    }

    private boolean ride(String driverId, UUID rideId, String condition) {
        return db.sql("""
                        INSERT INTO drivers AS d (driver_id, ride_id, version) VALUES (:driver, :ride, 1)
                        ON CONFLICT (driver_id) DO UPDATE
                            SET ride_id = :ride, offer_id = NULL, offer_until = NULL, version = d.version + 1
                            %s
                        RETURNING version""".formatted(condition))
                .param("driver", driverId).param("ride", rideId).query(Long.class).optional()
                .map(version -> {
                    events.driver(driverId, true, version);
                    return true;
                }).orElse(false);
    }

    /** The ride is over; the driver can be offered another. */
    void free(String driverId, UUID rideId) {
        db.sql("""
                        UPDATE drivers SET ride_id = NULL, version = version + 1
                        WHERE driver_id = :driver AND ride_id = :ride RETURNING version""")
                .param("driver", driverId).param("ride", rideId).query(Long.class).optional()
                .ifPresent(version -> events.driver(driverId, false, version));
    }
}
