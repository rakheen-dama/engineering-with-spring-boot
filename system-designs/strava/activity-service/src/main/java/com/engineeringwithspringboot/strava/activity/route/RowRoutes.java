package com.engineeringwithspringboot.strava.activity.route;

import com.engineeringwithspringboot.strava.activity.domain.Activity;
import com.engineeringwithspringboot.strava.activity.domain.GpsPoint;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 6's ❌ option, the source's Route table: a row per point. Its 24 bytes of data (two coordinates and a time)
 * come with a row header, the activity's id, a position and an index entry, every time.
 */
public class RowRoutes implements RouteStore {

    @Override
    public void write(JdbcClient db, Activity activity, List<GpsPoint> route) {
        db.sql("""
                INSERT INTO route_points (athlete_id, activity_id, seq, lat, lon, at)
                SELECT ?, ?, p.n - 1, p.lat, p.lon, p.at
                FROM unnest(?::float8[], ?::float8[], ?::timestamptz[]) WITH ORDINALITY AS p(lat, lon, at, n)""")
                .params(activity.athleteId(), activity.id(), route.stream().map(GpsPoint::lat).toArray(Double[]::new),
                        route.stream().map(GpsPoint::lon).toArray(Double[]::new),
                        route.stream().map(p -> p.at().toString()).toArray(String[]::new))
                .update();
    }

    @Override
    public Optional<List<GpsPoint>> read(JdbcClient db, Activity activity) {
        var route = db.sql("""
                SELECT lat, lon, at FROM route_points WHERE athlete_id = ? AND activity_id = ? ORDER BY seq""")
                .params(activity.athleteId(), activity.id())
                .query((rs, n) -> new GpsPoint(rs.getDouble(1), rs.getDouble(2), rs.getTimestamp(3).toInstant()))
                .list();
        return Optional.of(route);
    }

    @Override
    public void delete(JdbcClient db, Activity activity) {
        db.sql("DELETE FROM route_points WHERE athlete_id = ? AND activity_id = ?")
                .params(activity.athleteId(), activity.id()).update();
    }
}
