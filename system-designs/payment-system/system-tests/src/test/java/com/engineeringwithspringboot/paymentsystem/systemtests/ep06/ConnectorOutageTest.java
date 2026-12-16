package com.engineeringwithspringboot.paymentsystem.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Infra;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import java.time.Duration;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

/**
 * Episode 6: "isn't CDC a single point of failure?" Kafka Connect is killed; payments carry on (the API never
 * depended on it); their changes wait in the WAL, which the replication slot keeps; a new Connect resumes from the
 * position the old one saved, and the history is complete. Delayed, not lost. The cost is disk: the slot holds WAL
 * until it is read (README: max_slot_wal_keep_size).
 */
class ConnectorOutageTest extends SystemTest {

    @Test
    void changesMadeWhileConnectIsDownReachTheHistoryOnceItIsBack() throws Exception {
        Infra.stopConnect();
        var paid = new ArrayList<String>();
        try {
            for (int i = 0; i < 10; i++) {
                var id = newIntent(100 + i);
                assertThat(api.charge(id, Cards.APPROVED).ok().path("status").asString()).isEqualTo("succeeded");
                paid.add(id);
            }
            assertThat(retainedWalBytes()).as("WAL the slot keeps for the stopped connector").isPositive();
            assertThat(api.history(paid.getLast()).status()).as("no history yet: nothing reads the WAL").isEqualTo(404);
        } finally {
            Infra.startConnect();
        }

        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
            for (var id : paid) {
                assertThat(api.history(id).status()).as("history of %s", id).isEqualTo(200);
                assertThat(api.history(id).json()).as("history of %s", id).hasSize(5);   // 3 intent + 2 transaction
            }
        });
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
