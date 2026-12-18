package com.engineeringwithspringboot.showcase.contention.app.orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.contention.app.FrontrowTest;
import com.engineeringwithspringboot.showcase.contention.app.Database;
import com.engineeringwithspringboot.showcase.contention.app.Race;
import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import com.engineeringwithspringboot.showcase.contention.app.events.Ledger;
import com.engineeringwithspringboot.showcase.contention.app.support.Transactions;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Every path at the same time on one small event: named seats, best available, standing, mixed holds, paying,
 * releasing, lapsing holds, the sweeper and retention. One lock order for all of them (LockOrder) means no deadlock, so no
 * retry, and the books add up at the end.
 */
@FrontrowTest
class EveryoneAtOnceTest {

    @Autowired
    Events events;
    @Autowired
    Orders orders;
    @Autowired
    Ledger ledger;
    @Autowired
    Housekeeping housekeeping;
    @Autowired
    MeterRegistry meters;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    PostgreSQLContainer postgres;

    @RepeatedTest(5)
    void noPathDeadlocksWithAnother() {
        var database = new Database(jdbc);
        double before = retries();
        long event = events.create("everyone", 3, 10, 40).id();

        var all = Race.run(600, i -> {
            var random = new Random(i);
            var buyer = "buyer-" + i % 60;         // ten tabs each, so the limit's lock is contended as well
            if (i % 50 == 0) {
                housekeeping.sweep();
                jdbc.sql("""
                        UPDATE orders SET finished_at = now() - interval '31 days' WHERE id IN (
                            SELECT id FROM orders WHERE event_id = ? AND status = 'expired'
                            FOR UPDATE SKIP LOCKED)""").param(event).update();
                housekeeping.deleteOld();      // clears the pointers of seats that others are fighting over
                return null;
            }
            var seat = "" + (char) ('A' + random.nextInt(3));
            int n = 1 + random.nextInt(8);
            var request = switch (i % 4) {
                case 0 -> new HoldRequest(buyer, List.of(seat + (n + 2), seat + n, seat + (n + 1)), 0, 0);
                case 1 -> new HoldRequest(buyer, List.of(), 2, 1);
                case 2 -> new HoldRequest(buyer, List.of(seat + n), 0, 2);
                default -> new HoldRequest(buyer, List.of(), 0, 1 + random.nextInt(2));
            };
            var order = orders.hold(event, request).order();
            switch (random.nextInt(3)) {
                case 0 -> orders.pay(order.id(), buyer);
                case 1 -> orders.release(order.id(), buyer);
                default -> database.lapse(order.id());
            }
            return null;
        });

        assertThat(all.failed()).isEmpty();
        assertThat(all.won()).hasSizeGreaterThan(20);
        assertThat(retries()).as(() -> "deadlocks; Postgres says: " + postgres.getLogs().lines()
                .dropWhile(line -> !line.contains("deadlock detected")).limit(16).toList()).isEqualTo(before);
        var stats = ledger.stats(event, null);
        System.out.println("everyone at once: " + stats);
        assertThat(stats.problems()).isEmpty();
        assertThat(stats.orders().paidOrders()).isPositive();
    }

    private double retries() {
        return meters.get(Transactions.RETRIES).counters().stream().mapToDouble(c -> c.count()).sum();
    }
}
