package com.engineeringwithspringboot.uber.systemtests.ep03;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.location.LocationStore;
import com.engineeringwithspringboot.uber.location.LocationStore.Nearby;
import com.engineeringwithspringboot.uber.location.LocationStore.Ping;
import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.systemtests.support.Infra;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.sql.SQLException;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Three requirements for where positions are kept. A search costs what is near, not what is in the country. A ping,
 * worthless in five seconds, isn't written to disk. And a driver is found where their last ping put them.
 *
 * <p>40 drivers around the rider; 5,000 more at the same latitude, spread over 20 degrees of longitude.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
abstract class NearbyContract extends SystemTest {

    private static final int NEAR = 40;
    private static final int FAR = 5_000;
    private static final int RADIUS = 3_000;

    abstract String store();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.LOCATION, "location.store", store()).set(Service.LOCATION, "location.batch-interval", "3s");
    }

    @BeforeAll
    void aCountryFullOfDrivers() {
        var random = new Random(3);
        IntStream.range(0, NEAR).parallel().forEach(i -> ping("near-" + i, 1, CENTRE.plus(50 * (i % 7), 60 * i)));
        var far = random.doubles(FAR, -10, 10).toArray();
        IntStream.range(0, FAR).parallel().forEach(i -> ping("far-" + i, 1, new Place(CENTRE.lat() + far[i] / 1_000,
                CENTRE.lng() + far[i] + Math.copySign(0.1, far[i]))));
        eventually("everybody is on the map", () -> nearby(CENTRE).size(), NEAR);
    }

    @Test
    @Order(1)
    void theSearchSeesTheLatestPing() {
        ping("near-0", 2, CENTRE.plus(1_500, 0));
        assertThat(nearby(CENTRE.plus(1_500, 0))).first().satisfies(driver -> {
            assertThat(driver.driverId()).isEqualTo("near-0");
            assertThat(driver.metres()).isLessThan(5);
        });
    }

    @Test
    @Order(2)
    void aPingIsNotWrittenToDisk() throws Exception {
        Thread.sleep(3_500);                                       // a batch from the test before
        long before = wal();
        IntStream.range(0, 1_000).parallel().forEach(i -> ping("far-" + i, 2, CENTRE.plus(20_000, 10 * i)));
        Thread.sleep(3_500);                                       // the batch that may be waiting
        long bytes = (wal() - before) / 1_000;
        System.out.println(store() + ": " + bytes + " bytes of WAL per ping");
        assertThat(bytes).as("bytes of WAL per ping").isLessThan(20);
    }

    /**
     * location-service is stopped around it: a connection reports what it has read at the latest when it closes. Of the
     * Redis store this only says that Postgres has no part in it; what a search costs there is measured (SweepsTest).
     */
    @Test
    @Order(3)
    void aSearchCostsWhatIsNear() throws SQLException {
        system.stop(Service.LOCATION);
        long before = rowsRead();
        system.start(Service.LOCATION);
        for (int i = 0; i < 20; i++) {
            assertThat(nearby(CENTRE)).hasSize(NEAR);
        }
        system.stop(Service.LOCATION);
        long rows = (rowsRead() - before) / 20;
        system.start(Service.LOCATION);
        System.out.println(store() + ": " + rows + " rows read per search, " + NEAR + " drivers near");
        assertThat(rows).as("rows Postgres read per search").isLessThanOrEqualTo(3 * NEAR);
    }

    private void ping(String driver, long seq, Place at) {
        store0().ping(new Ping(driver, "s", seq, at.lat(), at.lng()));
    }

    private java.util.List<Nearby> nearby(Place at) {
        return store0().nearby(at.lat(), at.lng(), RADIUS, 1_000);
    }

    private LocationStore store0() {
        return system.bean(Service.LOCATION, LocationStore.class);
    }

    private static long wal() throws SQLException {
        return number("postgres", "SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), '0/0')::bigint");
    }

    private long rowsRead() throws SQLException {
        return number(system.locationsDatabase(), """
                SELECT coalesce(sum(seq_tup_read + coalesce(idx_tup_fetch, 0)), 0)::bigint
                FROM pg_stat_user_tables WHERE relname = 'positions'""");
    }

    private static long number(String database, String sql) throws SQLException {
        try (var connection = Infra.superuser(database); var statement = connection.createStatement();
             var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }
}
