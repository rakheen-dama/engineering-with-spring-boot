package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.support.Times;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The ride's row, until the end of the caller's transaction: the first lock of every step. */
@Component
class RideRows {

    record Locked(UUID id, RideStatus status, String riderId, String driverId, Instant matchBy) {

        /** 409, with how the ride is now. */
        Refused changed() {
            return new Refused(Code.RIDE_CHANGED).with("rideStatus", status);
        }
    }

    private final JdbcClient db;

    RideRows(JdbcClient db) {
        this.db = db;
    }

    Optional<Locked> lock(UUID rideId) {
        return db.sql("SELECT id, status, rider_id, driver_id, match_by FROM rides WHERE id = ? FOR UPDATE").param(rideId).query(RideRows::map)
                .optional();
    }

    /** For its rider and its driver; for everybody else it isn't there. */
    Locked lockFor(String personId, UUID rideId) {
        return db.sql("SELECT id, status, rider_id, driver_id, match_by FROM rides WHERE id = :id AND (rider_id = :me OR driver_id = :me) FOR UPDATE")
                .param("id", rideId).param("me", personId).query(RideRows::map).optional().orElseThrow(() -> new Refused(Code.NOT_FOUND));
    }

    private static Locked map(ResultSet row, int n) throws SQLException {
        return new Locked(row.getObject("id", UUID.class), RideStatus.valueOf(row.getString("status")), row.getString("rider_id"),
                row.getString("driver_id"), Times.read(row, "match_by"));
    }
}
