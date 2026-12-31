package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.fares.Fares;
import com.engineeringwithspringboot.showcase.uber.ride.fares.Place;
import com.engineeringwithspringboot.showcase.uber.ride.rides.Ride.CancelledBy;
import com.engineeringwithspringboot.showcase.uber.ride.rides.Ride.Driver;
import com.engineeringwithspringboot.showcase.uber.ride.support.Fact;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.support.Times;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads rides: each with its price, its people and how its search went, as they were at one moment. */
@Component
class RideViews {

    private static final int SHARDS = 3;

    private static final String SELECT = """
            SELECT r.id, r.status, r.driver_id, r.cancelled_by, r.requested_at, r.match_by, r.matched_at, r.picked_up_at, r.ended_at,
                   f.pickup_lat, f.pickup_lng, f.dest_lat, f.dest_lng, f.metres, f.seconds, f.cents,
                   rider.name AS rider_name, driver.name AS driver_name, driver.car, driver.plate,
                   search.asked, search.declined, search.silent, search.open_until, found.region, found.shard, found.regions_asked,
                   clock.now
            FROM (SELECT this_moment() AS now OFFSET 0) clock CROSS JOIN rides r
            JOIN fares f ON f.id = r.fare_id
            JOIN people rider ON rider.id = r.rider_id
            LEFT JOIN people driver ON driver.id = r.driver_id
            CROSS JOIN LATERAL (
                SELECT count(DISTINCT driver_id) FILTER (WHERE NOT not_pushed) AS asked,
                       count(*) FILTER (WHERE outcome = 'DECLINED') AS declined,
                       count(*) FILTER (WHERE outcome IS NULL AND expires_at <= clock.now) AS silent,
                       max(expires_at) FILTER (WHERE outcome IS NULL AND expires_at > clock.now) AS open_until
                FROM offers WHERE ride_id = r.id) search
            LEFT JOIN LATERAL (
                SELECT region, shard, regions_asked FROM offers WHERE ride_id = r.id AND region IS NOT NULL
                ORDER BY offered_at DESC LIMIT 1) found ON true
            """;

    /** {@code driverId} is null until the match. */
    record View(Ride ride, String driverId, RidePage page) {
    }

    private final JdbcClient db;

    RideViews(JdbcClient db) {
        this.db = db;
    }

    /** For whoever has made sure that the caller may see it. */
    RidePage page(UUID rideId) {
        return db.sql(SELECT + "WHERE r.id = ?").param(rideId).query(RideViews::map).single().page();
    }

    /** For its rider and its driver; for everybody else it isn't there. */
    View of(String personId, UUID rideId) {
        return db.sql(SELECT + "WHERE r.id = :id AND (r.rider_id = :me OR r.driver_id = :me)").param("id", rideId).param("me", personId)
                .query(RideViews::map).optional().orElseThrow(() -> new Refused(Code.NOT_FOUND));
    }

    Optional<Ride> underWay(String riderId) {
        return db.sql(SELECT + "WHERE r.rider_id = ? AND r.status IN ('MATCHING', 'MATCHED', 'PICKED_UP')").param(riderId)
                .query(RideViews::map).optional().map(View::ride);
    }

    /** The ride in a driver's row, unless it has just ended. */
    Optional<Ride> driven(UUID rideId) {
        return db.sql(SELECT + "WHERE r.id = ? AND r.status IN ('MATCHED', 'PICKED_UP')").param(rideId).query(RideViews::map).optional()
                .map(View::ride);
    }

    /** Rides that are over, the latest request first, from {@code before} on. */
    List<Ride> over(String personId, boolean drives, Cursor before, int limit) {
        return db.sql(SELECT + "WHERE " + (drives ? "r.driver_id" : "r.rider_id") + """
                         = :me AND r.status IN ('COMPLETED', 'CANCELLED', 'NO_DRIVERS')
                        AND (r.requested_at, r.id) < (:at, :id)
                        ORDER BY r.requested_at DESC, r.id DESC LIMIT :limit""")
                .param("me", personId).param("at", Times.parameter(before.requestedAt())).param("id", before.rideId())
                .param("limit", limit).query(RideViews::map).list().stream().map(View::ride).toList();
    }

    List<Ride> latest(int limit) {
        return db.sql(SELECT + "ORDER BY r.requested_at DESC, r.id DESC LIMIT ?").param(limit).query(RideViews::map).list().stream()
                .map(View::ride).toList();
    }

    Instant now() {
        return db.sql("SELECT this_moment() AS now").query((row, n) -> Times.read(row, "now")).single();
    }

    private static View map(ResultSet row, int n) throws SQLException {
        var driver = row.getString("driver_name");
        var cancelledBy = row.getString("cancelled_by");
        var ride = new Ride(row.getObject("id", UUID.class), RideStatus.valueOf(row.getString("status")), row.getString("rider_name"),
                driver == null ? null : new Driver(driver, row.getString("car"), row.getString("plate")),
                new Place(row.getDouble("pickup_lat"), row.getDouble("pickup_lng")),
                new Place(row.getDouble("dest_lat"), row.getDouble("dest_lng")),
                row.getInt("metres"), row.getInt("seconds"), row.getInt("cents"), Fares.CURRENCY,
                Times.read(row, "requested_at"), Times.read(row, "match_by"), Times.read(row, "matched_at"), Times.read(row, "picked_up_at"),
                Times.read(row, "ended_at"), cancelledBy == null ? null : CancelledBy.valueOf(cancelledBy), row.getInt("asked"));
        return new View(ride, row.getString("driver_id"), new RidePage(ride, Times.read(row, "now"), facts(ride, row)));
    }

    /** contracts/README.md, "Facts". */
    private static List<Fact> facts(Ride ride, ResultSet row) throws SQLException {
        var facts = new ArrayList<Fact>();
        var region = row.getString("region");
        if (region != null) {
            facts.add(new Fact("region", "Region %s, shard %d of %d; %s asked".formatted(region, row.getInt("shard") + 1, SHARDS,
                    Fact.count(row.getInt("regions_asked"), "region"))));
        }
        var openUntil = Times.read(row, "open_until");
        if (ride.status() == RideStatus.MATCHING && openUntil != null) {
            facts.add(new Fact("reserved", "Driver reserved until {at}", openUntil));
        }
        if (ride.asked() > 0) {
            var answers = new ArrayList<String>();
            if (row.getInt("declined") > 0) {
                answers.add(row.getInt("declined") + " said no");
            }
            if (row.getInt("silent") > 0) {
                answers.add(row.getInt("silent") + " didn't answer");
            }
            facts.add(new Fact("asked", Fact.count(ride.asked(), "driver") + " asked"
                    + (answers.isEmpty() ? "" : ": " + String.join(", ", answers))));
        }
        if (ride.status() == RideStatus.NO_DRIVERS) {
            facts.add(new Fact("minute-over", "Closed by ride-service: the minute was over"));
        }
        return facts;
    }
}
