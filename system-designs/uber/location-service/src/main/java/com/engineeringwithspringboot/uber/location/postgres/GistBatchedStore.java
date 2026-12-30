package com.engineeringwithspringboot.uber.location.postgres;

import com.engineeringwithspringboot.uber.location.LocationProperties;
import com.engineeringwithspringboot.uber.location.LocationStore;
import java.time.InstantSource;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ❌ An index for places (GiST), and pings collected in memory and written together every few seconds. Searches are
 * cheap now, and a batch costs fewer commits. But until the next batch a search finds drivers where they used to be,
 * and every position still goes to disk.
 */
public class GistBatchedStore implements LocationStore {

    private static final Logger log = LoggerFactory.getLogger(GistBatchedStore.class);

    private record Waiting(Ping ping, OffsetDateTime at) {
    }

    private final PostgresDatabase database;
    private final InstantSource clock;
    private final LocationProperties properties;
    private final ConcurrentHashMap<String, Waiting> waiting = new ConcurrentHashMap<>();
    private final ScheduledExecutorService batches = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("position-batches").daemon().factory());

    public GistBatchedStore(PostgresDatabase database, InstantSource clock, LocationProperties properties) {
        this.database = database;
        this.clock = clock;
        this.properties = properties;
        long every = properties.batchInterval().toMillis();
        batches.scheduleWithFixedDelay(this::write, every, every, TimeUnit.MILLISECONDS);
    }

    @Override
    public void ping(Ping ping) {
        waiting.merge(ping.driverId(), new Waiting(ping, clock.instant().atOffset(ZoneOffset.UTC)), (before, now) ->
                before.ping().session().equals(ping.session()) && before.ping().seq() >= ping.seq() ? before : now);
    }

    private void write() {
        try {
            var batch = List.copyOf(waiting.values());
            if (batch.isEmpty()) {
                return;
            }
            database.db().sql("""
                            INSERT INTO positions AS p (driver_id, lat, lng, session, seq, seen_at)
                            SELECT * FROM unnest(:drivers::text[], :lats::float8[], :lngs::float8[], :sessions::text[],
                                                 :seqs::bigint[], :ats::timestamptz[])
                            ON CONFLICT (driver_id) DO UPDATE
                                SET lat = EXCLUDED.lat, lng = EXCLUDED.lng, session = EXCLUDED.session,
                                    seq = EXCLUDED.seq, seen_at = EXCLUDED.seen_at
                                WHERE p.session <> EXCLUDED.session OR p.seq < EXCLUDED.seq""")
                    .param("drivers", batch.stream().map(w -> w.ping().driverId()).toArray(String[]::new))
                    .param("lats", batch.stream().map(w -> w.ping().lat()).toArray(Double[]::new))
                    .param("lngs", batch.stream().map(w -> w.ping().lng()).toArray(Double[]::new))
                    .param("sessions", batch.stream().map(w -> w.ping().session()).toArray(String[]::new))
                    .param("seqs", batch.stream().map(w -> w.ping().seq()).toArray(Long[]::new))
                    .param("ats", batch.stream().map(w -> w.at().toString()).toArray(String[]::new))
                    .update();
            batch.forEach(written -> waiting.remove(written.ping().driverId(), written));
        } catch (RuntimeException e) {
            log.warn("a batch of positions was not written; the next one has them: {}", e.toString());
        }
    }

    @Override
    public List<Nearby> nearby(double lat, double lng, int radiusMetres, int limit) {
        return database.db().sql("""
                        SELECT driver_id, metres FROM (
                            SELECT driver_id, earth_distance(ll_to_earth(:lat, :lng), ll_to_earth(lat, lng)) AS metres
                            FROM positions
                            WHERE earth_box(ll_to_earth(:lat, :lng), :radius) @> ll_to_earth(lat, lng)
                              AND NOT busy AND seen_at >= :cutoff) near
                        WHERE metres <= :radius ORDER BY metres LIMIT :limit""")
                .param("lat", lat).param("lng", lng).param("radius", radiusMetres).param("limit", limit)
                .param("cutoff", TableStore.cutoff(clock, properties)).query(Nearby.class).list();
    }

    @Override
    public void busy(String driverId, boolean busy, long version) {
        TableStore.markBusy(database, driverId, busy, version);
    }

    @Override
    public void close() {
        batches.shutdownNow();
        database.close();
    }
}
