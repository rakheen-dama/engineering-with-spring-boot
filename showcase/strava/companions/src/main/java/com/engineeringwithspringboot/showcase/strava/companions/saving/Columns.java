package com.engineeringwithspringboot.showcase.strava.companions.saving;

import com.engineeringwithspringboot.showcase.strava.companions.recording.Point;
import java.util.List;

/** Points as the API has them. */
record Columns(double[] lat, double[] lon, long[] at) {

    static Columns of(List<Point> points) {
        return new Columns(points.stream().mapToDouble(Point::lat).toArray(), points.stream().mapToDouble(Point::lon).toArray(),
                points.stream().mapToLong(Point::at).toArray());
    }
}
