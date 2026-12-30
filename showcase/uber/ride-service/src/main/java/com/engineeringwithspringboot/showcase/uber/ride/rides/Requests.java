package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.events.RideEvents;
import com.engineeringwithspringboot.showcase.uber.ride.support.Fact;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.support.Times;
import com.engineeringwithspringboot.showcase.uber.ride.support.Transactions;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Requesting a ride (contracts/rides.md). An app whose answer got lost asks again and can't know that it was heard: a fare buys
 * one ride, and whoever repeats the request gets that one. And a person has one ride at a time, whatever they have prices for.
 */
@Component
class Requests {

    /** {@code created} is false if this fare had its ride already. */
    record Requested(RidePage ride, boolean created) {
    }

    private record Fare(double lat, double lng, boolean over) {
    }

    private static final int TRIES = 3;

    private final JdbcClient db;
    private final Transactions transactions;
    private final RideViews views;
    private final RideEvents events;

    Requests(JdbcClient db, Transactions transactions, RideViews views, RideEvents events) {
        this.db = db;
        this.transactions = transactions;
        this.views = views;
        this.events = events;
    }

    Requested request(String riderId, UUID fareId) {
        return transactions.run(() -> {
            // Ten requests for one fare stand in line here, and the time is read once it is our turn.
            db.sql("SELECT id FROM fares WHERE id = ? AND rider_id = ? FOR UPDATE").params(fareId, riderId).query(UUID.class).optional()
                    .orElseThrow(() -> new Refused(Code.NOT_FOUND));
            var before = db.sql("SELECT id FROM rides WHERE fare_id = ?").param(fareId).query(UUID.class).optional();
            if (before.isPresent()) {
                return new Requested(views.page(before.get()).withFirst(new Fact("same-fare", "Same fare again: this ride already existed")), false);
            }
            var fare = db.sql("SELECT pickup_lat AS lat, pickup_lng AS lng, expires_at <= this_moment() AS over FROM fares WHERE id = ?")
                    .param(fareId).query(Fare.class).single();
            if (fare.over()) {
                throw new Refused(Code.FARE_EXPIRED);
            }
            var rideId = UUID.randomUUID();
            var matchBy = insert(rideId, riderId, fareId);
            db.sql("UPDATE fares SET bought = true WHERE id = ?").param(fareId).update();
            events.requested(rideId, fare.lat(), fare.lng(), matchBy);
            return new Requested(views.page(rideId).withFirst(new Fact("handed-over", "Ride and search saved in one transaction")), true);
        });
    }

    /**
     * The index rides_one_active decides: if this rider requests with another fare at this moment, the insert waits there for how
     * that ends. No row: they have a ride. If that has ended before it could be read, there is nothing in the way any more.
     */
    private Instant insert(UUID rideId, String riderId, UUID fareId) {
        for (int i = 0; i < TRIES; i++) {
            Optional<Instant> matchBy = db.sql("""
                            INSERT INTO rides (id, fare_id, rider_id, status, requested_at, match_by)
                            SELECT :id, :fare, :rider, 'MATCHING', now, now + interval '60 seconds' FROM (SELECT this_moment() AS now OFFSET 0) clock
                            ON CONFLICT DO NOTHING RETURNING match_by""")
                    .param("id", rideId).param("fare", fareId).param("rider", riderId)
                    .query((row, n) -> Times.read(row, "match_by")).optional();
            if (matchBy.isPresent()) {
                return matchBy.get();
            }
            var active = db.sql("SELECT id FROM rides WHERE rider_id = ? AND status IN ('MATCHING', 'MATCHED', 'PICKED_UP')").param(riderId)
                    .query(UUID.class).optional();
            if (active.isPresent()) {
                throw new Refused(Code.RIDE_ACTIVE).with("rideId", active.get());
            }
        }
        throw new Refused(Code.BUSY);
    }
}
