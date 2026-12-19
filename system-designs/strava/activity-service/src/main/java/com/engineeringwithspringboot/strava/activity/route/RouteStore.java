package com.engineeringwithspringboot.strava.activity.route;

import com.engineeringwithspringboot.strava.activity.domain.Activity;
import com.engineeringwithspringboot.strava.activity.domain.GpsPoint;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 6: how a finished activity's route is stored in its shard. */
public interface RouteStore {

    /** Called before the transaction that writes the route: whatever tables it needs. */
    default void prepare(JdbcClient db, Activity activity) {
    }

    void write(JdbcClient db, Activity activity, List<GpsPoint> route);

    /** Empty if the route isn't in this store (it may have been archived meanwhile). */
    Optional<List<GpsPoint>> read(JdbcClient db, Activity activity);

    void delete(JdbcClient db, Activity activity);
}
