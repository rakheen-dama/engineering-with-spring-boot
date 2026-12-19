package com.engineeringwithspringboot.strava.activity.route;

import com.engineeringwithspringboot.strava.activity.domain.Activity;
import com.engineeringwithspringboot.strava.activity.domain.GpsPoint;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 6's fix: the whole route in one value ({@link RouteCodec}), in the partition of the month it was started.
 * Nobody reads a single point: an activity's page draws all of them.
 */
public class PackedRoutes implements RouteStore {

    @Override
    public void prepare(JdbcClient db, Activity activity) {
        Partitions.ensure(db, Partitions.monthOf(activity));
    }

    @Override
    public void write(JdbcClient db, Activity activity, List<GpsPoint> route) {
        db.sql("INSERT INTO routes (month, athlete_id, activity_id, data) VALUES (?, ?, ?, ?)")
                .params(Partitions.monthOf(activity), activity.athleteId(), activity.id(), RouteCodec.encode(route)).update();
    }

    @Override
    public Optional<List<GpsPoint>> read(JdbcClient db, Activity activity) {
        return db.sql("SELECT data FROM routes WHERE month = ? AND athlete_id = ? AND activity_id = ?")
                .params(Partitions.monthOf(activity), activity.athleteId(), activity.id()).query(byte[].class).optional()
                .map(RouteCodec::decode);
    }

    @Override
    public void delete(JdbcClient db, Activity activity) {
        db.sql("DELETE FROM routes WHERE month = ? AND athlete_id = ? AND activity_id = ?")
                .params(Partitions.monthOf(activity), activity.athleteId(), activity.id()).update();
    }
}
