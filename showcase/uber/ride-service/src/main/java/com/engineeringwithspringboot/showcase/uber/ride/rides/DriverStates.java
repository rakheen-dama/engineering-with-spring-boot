package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.fares.Fares;
import com.engineeringwithspringboot.showcase.uber.ride.fares.Place;
import com.engineeringwithspringboot.showcase.uber.ride.rides.DriverNow.OpenOffer;
import com.engineeringwithspringboot.showcase.uber.ride.support.Fact;
import com.engineeringwithspringboot.showcase.uber.ride.support.Times;
import com.engineeringwithspringboot.showcase.uber.ride.support.Transactions;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What a driver's own page asks and says about them. */
@Component
class DriverStates {

    private record State(OpenOffer offer, UUID rideId, Instant restingUntil, Instant now) {
    }

    private final JdbcClient db;
    private final Transactions transactions;
    private final Drivers drivers;
    private final RideViews rides;

    DriverStates(JdbcClient db, Transactions transactions, Drivers drivers, RideViews rides) {
        this.db = db;
        this.transactions = transactions;
        this.drivers = drivers;
        this.rides = rides;
    }

    /** An offer in the driver's row that has ended is one that they didn't answer. */
    DriverNow now(String driverId) {
        var state = db.sql("""
                        SELECT d.ride_id AS driving, clock.now, d.offer_until > clock.now AS open,
                               CASE WHEN d.offer_until <= clock.now AND d.offer_until + interval '2 minutes' > clock.now
                                    THEN d.offer_until + interval '2 minutes' END AS resting_until,
                               o.id AS offer_id, o.ride_id, o.expires_at, rider.name AS rider_name,
                               f.pickup_lat, f.pickup_lng, f.metres, f.seconds, f.cents
                        FROM (SELECT this_moment() AS now OFFSET 0) clock CROSS JOIN drivers d
                        LEFT JOIN offers o ON o.id = d.offer_id
                        LEFT JOIN rides r ON r.id = o.ride_id
                        LEFT JOIN fares f ON f.id = r.fare_id
                        LEFT JOIN people rider ON rider.id = r.rider_id
                        WHERE d.driver_id = ?""").param(driverId).query(DriverStates::map).single();
        var ride = state.rideId() == null ? null : rides.driven(state.rideId()).orElse(null);
        return new DriverNow(state.offer(), ride, state.restingUntil(), state.now(), state.restingUntil() == null ? List.of()
                : List.of(new Fact("resting", "Offer not answered: left alone until {at}", state.restingUntil())));
    }

    DriverNow back(String driverId) {
        return transactions.run(() -> {
            drivers.back(driverId);
            return now(driverId);
        });
    }

    private static State map(ResultSet row, int n) throws SQLException {
        var offer = !row.getBoolean("open") ? null : new OpenOffer(row.getObject("offer_id", UUID.class),
                row.getObject("ride_id", UUID.class), row.getString("rider_name"),
                new Place(row.getDouble("pickup_lat"), row.getDouble("pickup_lng")), row.getInt("metres"), row.getInt("seconds"),
                row.getInt("cents"), Fares.CURRENCY, Times.read(row, "expires_at"));
        return new State(offer, row.getObject("driving", UUID.class), Times.read(row, "resting_until"), Times.read(row, "now"));
    }
}
