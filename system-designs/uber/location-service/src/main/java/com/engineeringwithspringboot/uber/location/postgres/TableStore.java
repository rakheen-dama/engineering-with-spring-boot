package com.engineeringwithspringboot.uber.location.postgres;

import com.engineeringwithspringboot.uber.location.LocationProperties;
import com.engineeringwithspringboot.uber.location.LocationProperties.Expiry;
import com.engineeringwithspringboot.uber.location.LocationStore;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;

/**
 * ❌ The source's first design: a row per driver, updated by every ping, and an index on a coordinate. The index finds
 * everybody at the rider's latitude, all the way round the world, and their longitudes are then looked at one by one.
 * And each ping is written to the write-ahead log, to survive a crash that would be over after the next ping anyway.
 */
public class TableStore implements LocationStore {

    static final String UPSERT = """
            INSERT INTO positions AS p (driver_id, lat, lng, session, seq, seen_at)
            VALUES (:driver, :lat, :lng, :session, :seq, :at)
            ON CONFLICT (driver_id) DO UPDATE
                SET lat = EXCLUDED.lat, lng = EXCLUDED.lng, session = EXCLUDED.session, seq = EXCLUDED.seq,
                    seen_at = EXCLUDED.seen_at
                WHERE p.session <> EXCLUDED.session OR p.seq < EXCLUDED.seq""";

    private static final double METRES_PER_DEGREE = 111_226;

    private final PostgresDatabase database;
    private final InstantSource clock;
    private final LocationProperties properties;

    public TableStore(PostgresDatabase database, InstantSource clock, LocationProperties properties) {
        this.database = database;
        this.clock = clock;
        this.properties = properties;
    }

    @Override
    public void ping(Ping ping) {
        database.db().sql(UPSERT).param("driver", ping.driverId()).param("lat", ping.lat()).param("lng", ping.lng())
                .param("session", ping.session()).param("seq", ping.seq())
                .param("at", clock.instant().atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public List<Nearby> nearby(double lat, double lng, int radiusMetres, int limit) {
        double north = radiusMetres / METRES_PER_DEGREE;
        double east = north / Math.cos(Math.toRadians(lat));
        return database.db().sql("""
                        SELECT driver_id, metres FROM (
                            SELECT driver_id, 2 * 6372797.56 * asin(sqrt(
                                       sin(radians(lat - :lat) / 2) ^ 2
                                       + cos(radians(:lat)) * cos(radians(lat)) * sin(radians(lng - :lng) / 2) ^ 2)) AS metres
                            FROM positions
                            WHERE lat BETWEEN :lat - :north AND :lat + :north AND lng BETWEEN :lng - :east AND :lng + :east
                              AND NOT busy AND seen_at >= :cutoff) near
                        WHERE metres <= :radius ORDER BY metres LIMIT :limit""")
                .param("lat", lat).param("lng", lng).param("north", north).param("east", east)
                .param("radius", radiusMetres).param("limit", limit).param("cutoff", cutoff(clock, properties))
                .query(Nearby.class).list();
    }

    @Override
    public void busy(String driverId, boolean busy, long version) {
        markBusy(database, driverId, busy, version);
    }

    static void markBusy(PostgresDatabase database, String driverId, boolean busy, long version) {
        database.db().sql("UPDATE positions SET busy = ?, version = ? WHERE driver_id = ? AND version < ?")
                .params(busy, version, driverId, version).update();
    }

    static java.time.OffsetDateTime cutoff(InstantSource clock, LocationProperties properties) {
        var since = properties.expiry() == Expiry.NONE ? Instant.EPOCH
                : clock.instant().minus(properties.forgetAfter());
        return since.atOffset(ZoneOffset.UTC);
    }

    @Override
    public void close() {
        database.close();
    }
}
