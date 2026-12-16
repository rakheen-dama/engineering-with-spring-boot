package com.engineeringwithspringboot.paymentsystem.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 6, the slot's cost: WAL is shared by every database on the server, and the slot keeps it until Debezium
 * confirms a position, which it can do only on a change in the payments database. While payments are quiet and
 * another service writes, the slot must still let that WAL go: Debezium's heartbeat runs an UPDATE of
 * {@code cdc_heartbeat} in the payments database (V2), giving it a change to confirm. Found by the CDC measurement:
 * without it, the slot held the other databases' WAL until the next payment.
 */
class QuietDatabaseTest extends SystemTest {

    @Test
    void aQuietPaymentsDatabaseDoesNotHoldTheOtherServicesWal() throws Exception {
        try (var other = system.connect(Service.RECONCILIATION); var statement = other.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS wal_filler (id bigserial, pad text)");
            statement.execute("INSERT INTO wal_filler (pad) SELECT repeat('x', 1000) FROM generate_series(1, 8000)");
        }

        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(500)).untilAsserted(() ->
                assertThat(retainedWalBytes()).as("WAL the payments slot holds, after ~8 MB written elsewhere")
                        .isLessThan(1024 * 1024));
    }

    private long retainedWalBytes() throws Exception {
        try (var connection = system.connect(Service.PAYMENTS); var statement = connection.createStatement()) {
            var rs = statement.executeQuery("SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), confirmed_flush_lsn) "
                    + "FROM pg_replication_slots WHERE slot_name = '" + system.slot() + "'");
            rs.next();
            return rs.getLong(1);
        }
    }
}
