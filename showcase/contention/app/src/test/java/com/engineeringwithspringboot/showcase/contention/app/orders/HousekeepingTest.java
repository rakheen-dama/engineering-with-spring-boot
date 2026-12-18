package com.engineeringwithspringboot.showcase.contention.app.orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.contention.app.Database;
import com.engineeringwithspringboot.showcase.contention.app.FrontrowTest;
import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@FrontrowTest
class HousekeepingTest {

    @Autowired
    Events events;
    @Autowired
    Orders orders;
    @Autowired
    Housekeeping housekeeping;
    @Autowired
    JdbcClient jdbc;

    @Test
    void marksLapsedHoldsAndDeletesOnlyOldOnesThatCameToNothing() {
        long event = events.create("housekeeping", 1, 10, 0).id();
        var live = hold(event, "alice", "A1");
        var lapsed = hold(event, "bob", "A2");
        var released = hold(event, "carol", "A3");
        var paid = hold(event, "dave", "A4");
        new Database(jdbc).lapse(lapsed);
        orders.release(released, "carol");
        orders.pay(paid, "dave");

        housekeeping.sweep();
        assertThat(status(live)).isEqualTo("held");
        assertThat(status(lapsed)).isEqualTo("expired");

        jdbc.sql("UPDATE orders SET finished_at = now() - interval '31 days' WHERE event_id = ? AND finished_at IS NOT NULL")
                .param(event).update();
        housekeeping.deleteOld();
        assertThat(status(released)).isNull();
        assertThat(status(paid)).isEqualTo("paid");
        assertThat(status(lapsed)).as("nobody took its seat again, and it goes all the same").isNull();
        assertThat(status(live)).isEqualTo("held");
        hold(event, "erin", "A2");
    }

    private UUID hold(long event, String buyer, String seat) {
        return orders.hold(event, HoldRequest.seats(buyer, seat)).order().id();
    }

    private String status(UUID order) {
        return jdbc.sql("SELECT status FROM orders WHERE id = ?").param(order).query(String.class).optional().orElse(null);
    }
}
