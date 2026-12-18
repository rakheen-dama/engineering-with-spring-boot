package com.engineeringwithspringboot.showcase.contention.app.seats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.contention.app.Database;
import com.engineeringwithspringboot.showcase.contention.app.FrontrowTest;
import com.engineeringwithspringboot.showcase.contention.app.Race;
import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import com.engineeringwithspringboot.showcase.contention.app.orders.HoldRequest;
import com.engineeringwithspringboot.showcase.contention.app.orders.Orders;
import com.engineeringwithspringboot.showcase.contention.app.support.Refused;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Groups asking for seats together, all at once (the lesson's block contract, episode 4). */
@FrontrowTest
class BestAvailableTest {

    @Autowired
    Events events;
    @Autowired
    Orders orders;
    @Autowired
    JdbcClient jdbc;

    @Test
    void everyGroupGetsAdjacentSeatsAndNoSeatIsShared() {
        long event = events.create("groups", 10, 20, 0).id();

        var groups = Race.run(200, i -> orders.hold(event, HoldRequest.best("group-" + i, 4)).order());

        assertThat(groups.failed()).isEmpty();
        assertThat(groups.won()).as("rows of 20 split into blocks of 4").hasSize(50);
        assertThat(groups.refused(Refused.Code.SOLD_OUT)).isEqualTo(150);
        var seen = new HashSet<String>();
        for (var order : groups.won()) {
            assertThat(new Database(jdbc).seatsOf(order.id())).isEqualTo(order.seats());
            assertThat(adjacent(order.seats())).as("%s next to each other", order.seats()).isTrue();
            assertThat(seen.addAll(order.seats()) && seen.containsAll(order.seats())).isTrue();
        }
        assertThat(seen).hasSize(200);
    }

    @Test
    void saysSoWhenNoBlockIsLeftAndHoldsNothing() {
        long event = events.create("gaps", 1, 5, 0).id();
        orders.hold(event, HoldRequest.seats("alice", "A2", "A4"));

        assertThatThrownBy(() -> orders.hold(event, HoldRequest.best("bob", 2)))
                .isInstanceOf(Refused.class).hasMessage("No 2 seats together are free");
        assertThat(new Database(jdbc).orders(event)).isEqualTo(1);
        assertThat(orders.hold(event, HoldRequest.best("bob", 1)).order().seats()).containsExactly("A1");
    }

    private static boolean adjacent(List<String> labels) {
        var seats = labels.stream().map(SeatLabel::parse).toList();
        for (int i = 1; i < seats.size(); i++) {
            if (!seats.get(i).row().equals(seats.get(i - 1).row()) || seats.get(i).number() != seats.get(i - 1).number() + 1) {
                return false;
            }
        }
        return true;
    }
}
