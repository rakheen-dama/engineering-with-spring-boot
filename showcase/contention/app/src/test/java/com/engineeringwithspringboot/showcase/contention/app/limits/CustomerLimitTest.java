package com.engineeringwithspringboot.showcase.contention.app.limits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.contention.app.Database;
import com.engineeringwithspringboot.showcase.contention.app.FrontrowTest;
import com.engineeringwithspringboot.showcase.contention.app.Race;
import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import com.engineeringwithspringboot.showcase.contention.app.orders.HoldRequest;
import com.engineeringwithspringboot.showcase.contention.app.orders.Orders;
import com.engineeringwithspringboot.showcase.contention.app.support.Refused;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Four tickets per customer, counted when they are <em>held</em>, however many tabs the customer opens. The lesson
 * counts bookings only (episode 6); here live holds count too, and lapsed ones stop counting.
 */
@FrontrowTest
class CustomerLimitTest {

    @Autowired
    Events events;
    @Autowired
    Orders orders;
    @Autowired
    JdbcClient jdbc;

    /** Every tab takes a different seat, so no seat row makes them meet: only the limit can stop the fifth. */
    @Test
    void oneCustomerInTwentyTabsHoldsExactlyFour() {
        var database = new Database(jdbc);
        for (int round = 0; round < 5; round++) {
            long event = events.create("tabs", 2, 20, 0).id();

            var tabs = Race.run(20, i -> orders.hold(event, HoldRequest.seats("carol", "A" + (i + 1))));

            assertThat(tabs.failed()).isEmpty();
            assertThat(database.liveSeats(event, "carol")).as("seats carol holds").isEqualTo(4);
            assertThat(tabs.won()).as("tabs told 'held'").hasSize(4);
            assertThat(tabs.refused(Refused.Code.LIMIT_REACHED)).isEqualTo(16);
        }
    }

    /** The tabs race again at the moment four holds have lapsed but nothing has marked them yet. */
    @Test
    void lapsedHoldsStopCountingAndTheLimitStillHolds() {
        var database = new Database(jdbc);
        long event = events.create("second chance", 2, 20, 0).id();
        for (int i = 1; i <= 4; i++) {
            database.lapse(orders.hold(event, HoldRequest.seats("carol", "A" + i)).order().id());
        }

        var tabs = Race.run(20, i -> orders.hold(event, HoldRequest.seats("carol", "B" + (i + 1))));

        assertThat(tabs.failed()).isEmpty();
        assertThat(database.liveSeats(event, "carol")).isEqualTo(4);
        assertThat(tabs.won()).hasSize(4);
    }

    @Test
    void theLimitIsPerCustomerAndPerEvent() {
        long event = events.create("one", 1, 10, 0).id();
        long other = events.create("another", 1, 10, 0).id();
        orders.hold(event, HoldRequest.seats("carol", "A1", "A2", "A3"));

        assertThatThrownBy(() -> orders.hold(event, HoldRequest.seats("carol", "A4", "A5")))
                .isInstanceOf(Refused.class).hasMessage("You have 3 of 4 tickets for this event");
        orders.hold(event, HoldRequest.seats("carol", "A4"));
        orders.hold(event, HoldRequest.seats("bob", "A5"));
        orders.hold(other, HoldRequest.seats("carol", "A1"));
    }
}
