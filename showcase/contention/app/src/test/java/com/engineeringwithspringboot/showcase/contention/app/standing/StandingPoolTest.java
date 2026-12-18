package com.engineeringwithspringboot.showcase.contention.app.standing;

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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The standing tier (the lesson's inventory contract, episode 9). The pool is capped at 25 here: many refills. */
@FrontrowTest
class StandingPoolTest {

    @Autowired
    Events events;
    @Autowired
    Orders orders;
    @Autowired
    Ledger ledger;
    @Autowired
    JdbcClient jdbc;

    @Test
    void aRushSellsExactlyTheStock() {
        var database = new Database(jdbc);
        long event = events.create("standing rush", 0, 0, 300).id();

        var holds = Race.run(1_000, i -> orders.hold(event, HoldRequest.standing("buyer-" + i, 1)).order());

        assertThat(holds.failed()).isEmpty();
        assertThat(holds.won()).as("holds granted").hasSize(300);
        assertThat(database.standingHeld(event)).isEqualTo(300);
        assertThat(database.pool(event)).isLessThanOrEqualTo(FrontrowTest.POOL_CAP);

        var paid = Race.run(300, i -> orders.pay(holds.won().get(i).id(), holds.won().get(i).buyer()));
        assertThat(paid.failed()).isEmpty();
        assertThat(paid.won()).hasSize(300);
        assertThat(database.onHand(event)).isZero();
        assertThat(database.tickets(event)).isEqualTo(300);
        assertThat(ledger.stats(event, null).problems()).isEmpty();
    }

    @Test
    void abandonedAndReleasedHoldsGiveTheirTicketsBack() {
        var database = new Database(jdbc);
        long event = events.create("last one", 0, 0, 1).id();
        var alice = orders.hold(event, HoldRequest.standing("alice", 1)).order().id();
        assertThatThrownBy(() -> orders.hold(event, HoldRequest.standing("bob", 1)))
                .isInstanceOf(Refused.class).hasMessage("Standing is sold out");

        database.lapse(alice);
        var bob = orders.hold(event, HoldRequest.standing("bob", 1)).order().id();
        assertThatThrownBy(() -> orders.pay(alice, "alice")).isInstanceOfSatisfying(Refused.class,
                e -> assertThat(e.code()).isEqualTo(Refused.Code.HOLD_EXPIRED));

        orders.release(bob, "bob");
        orders.hold(event, HoldRequest.standing("carol", 1));
    }

    @Test
    void severalTicketsRespectTheStock() {
        long event = events.create("bundle", 0, 0, 5).id();

        orders.hold(event, HoldRequest.standing("alice", 3));
        assertThatThrownBy(() -> orders.hold(event, HoldRequest.standing("bob", 3)))
                .isInstanceOf(Refused.class).hasMessage("Only 2 standing left");
        orders.hold(event, HoldRequest.standing("bob", 2));
    }
}
