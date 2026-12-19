package com.engineeringwithspringboot.strava.phone;

import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A simulated athlete: a steady speed along a winding way, with GPS that is off by a few metres (slowly: each error is
 * close to the last one, as with real GPS). The same seed gives the same run. Positions have six decimals, 11 cm.
 */
public record Course(double lat, double lon, double metresPerSecond, double gpsErrorMetres, long seed) {

    private static final double METRES_PER_DEGREE = 111_195;

    /** A runner in Cape Town: 3 m/s, about 5:33 a kilometre. */
    public static Course run(long seed) {
        return new Course(-33.918861, 18.423300, 3, 2, seed);
    }

    /** A cyclist: 8 m/s, about 29 km/h. */
    public static Course ride(long seed) {
        return new Course(-33.918861, 18.423300, 8, 2, seed);
    }

    /** {@code n} fixes, one every {@code interval} from {@code start} on. */
    public List<GpsPoint> points(int n, Duration interval, Instant start) {
        var random = new Random(seed);
        double seconds = interval.toMillis() / 1000.0;
        double heading = random.nextDouble(2 * Math.PI);
        double north = 0;
        double east = 0;
        double errorNorth = 0;
        double errorEast = 0;
        var points = new ArrayList<GpsPoint>(n);
        for (int i = 0; i < n; i++) {
            errorNorth = 0.9 * errorNorth + random.nextGaussian() * gpsErrorMetres * 0.44;
            errorEast = 0.9 * errorEast + random.nextGaussian() * gpsErrorMetres * 0.44;
            points.add(new GpsPoint(sixDecimals(lat + (north + errorNorth) / METRES_PER_DEGREE),
                    sixDecimals(lon + (east + errorEast) / (METRES_PER_DEGREE * Math.cos(Math.toRadians(lat)))),
                    start.plus(interval.multipliedBy(i))));
            heading += random.nextGaussian() * 0.15;
            north += Math.cos(heading) * metresPerSecond * seconds;
            east += Math.sin(heading) * metresPerSecond * seconds;
        }
        return points;
    }

    private static double sixDecimals(double degrees) {
        return Math.round(degrees * 1e6) / 1e6;
    }
}
