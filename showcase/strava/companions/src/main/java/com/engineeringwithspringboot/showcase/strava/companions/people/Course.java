package com.engineeringwithspringboot.showcase.strava.companions.people;

import com.engineeringwithspringboot.showcase.strava.companions.recording.Point;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Type;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A simulated athlete: a steady speed along a winding way, with GPS that is off by a few metres (slowly: each error is
 * close to the last one, as with real GPS). The same seed gives the same way. Positions have six decimals, 11 cm.
 */
public record Course(String country, Type type, long seed) {

    private static final double METRES_PER_DEGREE = 111_195;
    private static final double GPS_ERROR_METRES = 2;

    private record Place(double lat, double lon) {
    }

    /** A run has a point every 5 s at 3 m/s, a ride one every 2 s at 8 m/s: the first at the start, the last at the end. */
    public List<Point> points(Instant start, Duration length) {
        int seconds = type == Type.RUN ? 5 : 2;
        int step = type == Type.RUN ? 15 : 16;                                  // metres from one point to the next
        int count = Math.toIntExact(length.toSeconds() / seconds) + 1;
        var place = switch (country) {
            case "GB" -> new Place(54.6013, -3.1347);       // Keswick
            case "NO" -> new Place(60.3913, 5.3221);        // Bergen
            case "ZA" -> new Place(-33.9189, 18.4233);      // Cape Town
            case "KE" -> new Place(0.6703, 35.5081);        // Iten
            default -> throw new IllegalArgumentException("no course there");
        };
        var random = new Random(seed);
        double heading = random.nextDouble(2 * Math.PI);
        double north = 0;
        double east = 0;
        double errorNorth = 0;
        double errorEast = 0;
        var points = new ArrayList<Point>(count);
        for (int i = 0; i < count; i++) {
            errorNorth = 0.9 * errorNorth + random.nextGaussian() * GPS_ERROR_METRES * 0.44;
            errorEast = 0.9 * errorEast + random.nextGaussian() * GPS_ERROR_METRES * 0.44;
            points.add(new Point(sixDecimals(place.lat + (north + errorNorth) / METRES_PER_DEGREE),
                    sixDecimals(place.lon + (east + errorEast) / (METRES_PER_DEGREE * Math.cos(Math.toRadians(place.lat)))),
                    start.toEpochMilli() + i * seconds * 1000L));
            heading += random.nextGaussian() * 0.15;
            north += Math.cos(heading) * step;
            east += Math.sin(heading) * step;
        }
        return points;
    }

    private static double sixDecimals(double degrees) {
        return Math.round(degrees * 1e6) / 1e6;
    }
}
