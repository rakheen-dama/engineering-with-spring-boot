package com.engineeringwithspringboot.showcase.contention.app.seats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.contention.app.Database;
import com.engineeringwithspringboot.showcase.contention.app.FrontrowTest;
import com.engineeringwithspringboot.showcase.contention.app.Race;
import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import com.engineeringwithspringboot.showcase.contention.app.events.Ledger;
import com.engineeringwithspringboot.showcase.contention.app.orders.HoldRequest;
import com.engineeringwithspringboot.showcase.contention.app.orders.Orders;
import com.engineeringwithspringboot.showcase.contention.app.support.Refused;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** One seat, one buyer (the lesson's seat and hold contracts, episodes 3 and 7), through hold and pay. */
@FrontrowTest
class SeatHoldTest {

    @Autowired
    Events events;
    @Autowired
    Orders orders;
    @Autowired
    Ledger ledger;
    @Autowired
    JdbcClient jdbc;

    @Test
    void fiveHundredBuyersForOneSeatAndOneGetsIt() {
        long event = events.create("front row", 10, 10, 0).id();

        var buyers = Race.run(500, i -> orders.hold(event, HoldRequest.seats("buyer-" + i, "A5")).order().id());

        assertThat(buyers.failed()).isEmpty();
        assertThat(buyers.won()).hasSize(1);
        assertThat(buyers.refused(Refused.Code.SEAT_TAKEN)).isEqualTo(499);
        assertThat(new Database(jdbc).seatsOf(buyers.won().getFirst())).containsExactly("A5");
    }

    @Test
    void aThousandBuyersOverAHundredSeatsSellEachSeatOnce() {
        long event = events.create("whole venue", 10, 10, 0).id();

        var buyers = Race.run(1_000, i -> {
            var label = SeatLabel.rowLabel(i / 10 % 10 + 1) + (i % 10 + 1);
            var order = orders.hold(event, HoldRequest.seats("buyer-" + i, label)).order();
            return orders.pay(order.id(), "buyer-" + i).order();
        });

        assertThat(buyers.failed()).isEmpty();
        assertThat(buyers.won()).hasSize(100);
        var stats = ledger.stats(event, null);
        assertThat(stats.problems()).isEmpty();
        assertThat(stats.seats()).isEqualTo(new Ledger.SeatBooks(100, 0, 0, 100, 100, 0));
    }

    @Test
    void aLapsedHoldCanBeTakenOverAndNoLongerPaid() {
        var database = new Database(jdbc);
        long event = events.create("takeover", 1, 1, 0).id();
        UUID alice = orders.hold(event, HoldRequest.seats("alice", "A1")).order().id();
        assertThatThrownBy(() -> orders.hold(event, HoldRequest.seats("bob", "A1")))
                .isInstanceOf(Refused.class).hasMessage("A1 was just taken");

        database.lapse(alice);      // nobody sweeps in this test: the deadline passing is enough

        assertThat(orders.get(alice, "alice").status()).isEqualTo("expired");
        var bob = orders.hold(event, HoldRequest.seats("bob", "A1")).order();
        assertThatThrownBy(() -> orders.pay(alice, "alice")).isInstanceOfSatisfying(Refused.class,
                e -> assertThat(e.code()).isEqualTo(Refused.Code.HOLD_EXPIRED));
        assertThat(orders.pay(bob.id(), "bob").order().tickets()).hasSize(1);
        assertThat(database.tickets(event)).isEqualTo(1);
    }

    @Test
    void onlyTheHolderCanPayOrLook() {
        long event = events.create("not yours", 1, 1, 0).id();
        UUID alice = orders.hold(event, HoldRequest.seats("alice", "A1")).order().id();

        for (Runnable step : new Runnable[] {() -> orders.pay(alice, "bob"), () -> orders.release(alice, "bob"),
                () -> orders.get(alice, "bob")}) {
            assertThatThrownBy(step::run).isInstanceOfSatisfying(Refused.class,
                    e -> assertThat(e.code()).isEqualTo(Refused.Code.NOT_YOURS));
        }
        orders.pay(alice, "alice");
        assertThatThrownBy(() -> orders.hold(event, HoldRequest.seats("bob", "A1"))).isInstanceOf(Refused.class);
    }
}
