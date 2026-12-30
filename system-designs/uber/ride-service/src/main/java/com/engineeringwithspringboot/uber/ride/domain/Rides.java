package com.engineeringwithspringboot.uber.ride.domain;

import com.engineeringwithspringboot.uber.ride.RideProperties;
import com.engineeringwithspringboot.uber.ride.assign.Assignment;
import com.engineeringwithspringboot.uber.ride.handoff.Handoff;
import com.engineeringwithspringboot.uber.ride.handoff.RideRequested;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** A ride from the request to the end. */
@Service
public class Rides {

    /** {@code created} is false when the request was a repeat of one that had already been taken. */
    public record Requested(Ride ride, boolean created) {
    }

    private record FareRow(String riderId, double pickupLat, double pickupLng, boolean expired) {
    }

    private record RideRow(UUID id, String riderId, String status, String driverId, double pickupLat, double pickupLng,
                           double destLat, double destLng, int cents, OffsetDateTime matchBy) {
    }

    private final JdbcClient db;
    private final TransactionTemplate transaction;
    private final RideProperties properties;
    private final Handoff handoff;
    private final Assignment assignment;
    private final Drivers drivers;

    Rides(JdbcClient db, TransactionTemplate transaction, RideProperties properties, Handoff handoff,
          Assignment assignment, Drivers drivers) {
        this.db = db;
        this.transaction = transaction;
        this.properties = properties;
        this.handoff = handoff;
        this.assignment = assignment;
        this.drivers = drivers;
    }

    /**
     * Episode 2. An app whose answer got lost asks again, and can't know that the first request was taken.
     * {@code insert} ❌ makes another ride, for which another driver sets off. {@code fare-once}: a fare buys one ride,
     * and the unique column says so even when both requests arrive at once.
     */
    public Requested request(String riderId, UUID fareId) {
        var id = UUID.randomUUID();
        var event = transaction.execute(tx -> {
            var fare = db.sql("""
                            SELECT rider_id, pickup_lat, pickup_lng, expires_at <= clock_timestamp() AS expired
                            FROM fares WHERE id = ?""")
                    .param(fareId).query(FareRow.class).optional()
                    .filter(f -> f.riderId().equals(riderId)).orElseThrow(() -> new NotFound("fare"));
            boolean once = properties.request() == RideProperties.Request.FARE_ONCE;
            if (fare.expired() && !(once && taken(fareId))) {
                throw new Refused("FARE_EXPIRED", "ask for a new estimate");
            }
            return db.sql("""
                            INSERT INTO rides (id, fare_id, request_key, rider_id, status, match_by)
                            VALUES (:id, :fare, :key, :rider, 'MATCHING',
                                    clock_timestamp() + :within * interval '1 millisecond')
                            ON CONFLICT (request_key) DO NOTHING RETURNING match_by""")
                    .param("id", id).param("fare", fareId).param("key", once ? fareId : null, java.sql.Types.OTHER)
                    .param("rider", riderId).param("within", properties.matchWithin().toMillis())
                    .query(OffsetDateTime.class).optional()
                    .map(matchBy -> {
                        var requested = new RideRequested(id, fare.pickupLat(), fare.pickupLng(), matchBy.toInstant());
                        handoff.requested(requested);
                        return requested;
                    }).orElse(null);
        });
        if (event == null) {
            var first = db.sql("SELECT id FROM rides WHERE request_key = ?").param(fareId).query(UUID.class).single();
            return new Requested(find(first), false);
        }
        handoff.committed(event);
        return new Requested(find(id), true);
    }

    private boolean taken(UUID fareId) {
        return db.sql("SELECT 1 FROM rides WHERE request_key = ?").param(fareId).query(Integer.class).optional()
                .isPresent();
    }

    /** For its rider and its driver only. */
    public Ride get(UUID rideId, String callerId) {
        var ride = find(rideId);
        if (!callerId.equals(ride.riderId()) && !callerId.equals(ride.driverId())) {
            throw new NotFound("ride");
        }
        return ride;
    }

    public void cancel(UUID rideId, String riderId) {
        if (!find(rideId).riderId().equals(riderId)) {
            throw new NotFound("ride");
        }
        assignment.cancel(rideId);
    }

    /** The search is over without a driver. If somebody accepted at the last moment, that stands. */
    public void giveUp(UUID rideId) {
        db.sql("UPDATE rides SET status = 'NO_DRIVERS', closed_at = clock_timestamp() WHERE id = ? AND status = 'MATCHING'")
                .param(rideId).update();
    }

    public void pickUp(UUID rideId, String driverId) {
        move(rideId, driverId, "MATCHED", "PICKED_UP");
    }

    public void complete(UUID rideId, String driverId) {
        transaction.executeWithoutResult(tx -> {
            move(rideId, driverId, "PICKED_UP", "COMPLETED");
            drivers.free(driverId, rideId);
        });
    }

    private void move(UUID rideId, String driverId, String from, String to) {
        int moved = db.sql("UPDATE rides SET status = :to WHERE id = :id AND driver_id = :driver AND status IN (:from, :to)")
                .param("to", to).param("id", rideId).param("driver", driverId).param("from", from).update();
        if (moved == 0) {
            throw new Refused("NOT_POSSIBLE", "not your ride, or not " + from);
        }
    }

    /** The ride's status, and its row until the end of the caller's transaction. */
    String lock(UUID rideId) {
        return db.sql("SELECT status FROM rides WHERE id = ? FOR UPDATE").param(rideId).query(String.class).optional()
                .orElseThrow(() -> new NotFound("ride"));
    }

    private Ride find(UUID rideId) {
        var r = db.sql("""
                        SELECT r.id, r.rider_id, r.status, r.driver_id, f.pickup_lat, f.pickup_lng, f.dest_lat, f.dest_lng,
                               f.cents, r.match_by
                        FROM rides r JOIN fares f ON f.id = r.fare_id WHERE r.id = ?""")
                .param(rideId).query(RideRow.class).optional().orElseThrow(() -> new NotFound("ride"));
        return new Ride(r.id(), r.riderId(), r.status(), r.driverId(), new Place(r.pickupLat(), r.pickupLng()),
                new Place(r.destLat(), r.destLng()), r.cents(), r.matchBy());
    }
}
