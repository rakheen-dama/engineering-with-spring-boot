package com.engineeringwithspringboot.uber.location;

import java.util.List;

/** Episode 3: where the drivers' positions are kept, and how the nearest ones are found. */
public interface LocationStore extends AutoCloseable {

    /**
     * Where a phone says it is.
     *
     * @param session made up by the phone when its app starts
     * @param seq     counts that session's pings, so that a late one can be told from a new one
     */
    record Ping(String driverId, String session, long seq, double lat, double lng) {
    }

    record Nearby(String driverId, double metres) {
    }

    void ping(Ping ping);

    /** The nearest drivers within the radius, nearest first. */
    List<Nearby> nearby(double lat, double lng, int radiusMetres, int limit);

    /** The driver is on a ride, or not any more (episode 8). An older version than the last one changes nothing. */
    void busy(String driverId, boolean busy, long version);

    @Override
    void close();
}
