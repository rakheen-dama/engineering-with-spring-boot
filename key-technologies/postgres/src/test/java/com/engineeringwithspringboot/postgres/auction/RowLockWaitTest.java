package com.engineeringwithspringboot.postgres.auction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Episode 6: with for-update, the second bidder waits on the first one's row lock, and pg_locks shows it. */
@PostgresIntegrationTest
class RowLockWaitTest {

    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired ForUpdate forUpdate;

    @Test
    void theSecondBidderWaitsForTheFirstOnesLock() throws Exception {
        jdbc.sql("TRUNCATE bids").update();
        jdbc.sql("DELETE FROM auctions").update();
        jdbc.sql("INSERT INTO auctions (id, max_bid) VALUES (1, 90)").update();

        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            // Bidder A takes the row lock and holds it.
            var first = executor.submit(() -> tx.execute(_ -> {
                jdbc.sql("SELECT max_bid FROM auctions WHERE id = 1 FOR UPDATE").query(Long.class).single();
                locked.countDown();
                await().until(() -> release.getCount() == 0);
                jdbc.sql("UPDATE auctions SET max_bid = 100 WHERE id = 1").update();
                return null;
            }));
            if (!locked.await(10, TimeUnit.SECONDS)) {
                release.countDown();
                first.get(); // rethrows bidder A's failure, if that is why it never took the lock
                throw new AssertionError("bidder A did not take the row lock within 10 s");
            }
            var second = executor.submit(() -> forUpdate.bid(1, 2, 95));

            // Postgres reports bidder B's backend waiting for a lock on a tuple of auctions, granted = false.
            await().atMost(Duration.ofSeconds(10)).until(() -> waitingForAuctionLocks() > 0);
            release.countDown();
            first.get();

            assertThat(second.get().accepted()).as("B saw A's $100 once the lock was released").isFalse();
        }
    }

    private long waitingForAuctionLocks() {
        return jdbc.sql("""
                SELECT count(*) FROM pg_locks l JOIN pg_stat_activity a ON a.pid = l.pid
                WHERE NOT l.granted AND a.wait_event_type = 'Lock' AND a.query LIKE '%FOR UPDATE%'
                """).query(Long.class).single();
    }
}
