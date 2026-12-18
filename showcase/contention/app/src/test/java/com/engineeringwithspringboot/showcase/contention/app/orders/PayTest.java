package com.engineeringwithspringboot.showcase.contention.app.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.contention.app.Database;
import com.engineeringwithspringboot.showcase.contention.app.FrontrowTest;
import com.engineeringwithspringboot.showcase.contention.app.Race;
import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import com.engineeringwithspringboot.showcase.contention.app.events.Ledger;
import com.engineeringwithspringboot.showcase.contention.app.support.Refused;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Paying is one transaction: everything the order holds is sold, once, or nothing is. */
@FrontrowTest
class PayTest {

    @Autowired
    Events events;
    @Autowired
    Orders orders;
    @Autowired
    Ledger ledger;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    DataSource dataSource;

    @Test
    void payingTwentyTimesAtOnceIssuesOneSetOfTickets() {
        var database = new Database(jdbc);
        long event = events.create("double click", 1, 5, 5).id();
        var order = orders.hold(event, new HoldRequest("alice", List.of("A1", "A2"), 0, 2)).order().id();

        var answers = Race.run(20, i -> orders.pay(order, "alice").order().tickets());

        assertThat(answers.failed()).isEmpty();
        assertThat(answers.won()).hasSize(20).containsOnly(answers.won().getFirst());
        assertThat(answers.won().getFirst()).extracting(Order.Ticket::seat).containsExactly("A1", "A2", null, null);
        assertThat(database.tickets(event)).isEqualTo(4);
        assertThat(database.onHand(event)).isEqualTo(3);
        assertThat(ledger.stats(event, null).problems()).isEmpty();
    }

    /**
     * The lesson's crash contract (episode 7): paying dies halfway. Here the last write is refused by the database,
     * after the seats were marked sold; the buyer still has the hold, nobody else can take the seat, and paying again
     * works.
     */
    @Test
    void aPaymentThatFailsHalfwayLeavesTheHoldAsItWas() {
        var database = new Database(jdbc);
        long event = events.create("crash", 1, 2, 0).id();
        var alice = orders.hold(event, HoldRequest.seats("alice", "A1")).order();
        var seat = jdbc.sql("SELECT id FROM seats WHERE event_id = ? AND seat_number = 1").param(event).query(Long.class).single();
        jdbc.sql("INSERT INTO tickets (order_id, event_id, seat_id) VALUES (?, ?, ?)")
                .param(alice.id()).param(event).param(seat).update();      // the unique index will refuse the second one

        assertThatThrownBy(() -> orders.pay(alice.id(), "alice")).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(database.seatsSold(event)).isZero();
        assertThat(orders.get(alice.id(), "alice").status()).isEqualTo("held");
        assertThatThrownBy(() -> orders.hold(event, HoldRequest.seats("bob", "A1"))).isInstanceOf(Refused.class);
        jdbc.sql("DELETE FROM tickets WHERE event_id = ?").param(event).update();
        assertThat(orders.pay(alice.id(), "alice").order().tickets()).hasSize(1);
    }

    /**
     * A payment that begins before the deadline, waits for a lock, and gets it after the deadline, when the ticket
     * has been given to somebody else. Judged by the time the transaction began, it would go through: two tickets for
     * a stock of one. See LockOrder, "The clock is read last".
     */
    @Test
    void aPaymentThatWaitsAcrossItsDeadlineIsRefused() throws Exception {
        var database = new Database(jdbc);
        long event = events.create("deadline", 0, 0, 1).id();
        UUID alice = orders.hold(event, HoldRequest.standing("alice", 1)).order().id();
        database.expireIn(alice, Duration.ofMillis(1_500));

        CompletableFuture<Order> payment;
        try (var blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (var lock = blocker.prepareStatement("SELECT 1 FROM orders WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, alice);
                lock.executeQuery();
            }
            payment = CompletableFuture.supplyAsync(() -> orders.pay(alice, "alice").order());
            Awaitility.await().atMost(Duration.ofSeconds(1)).until(() -> waitingForLocks() > 0);   // began in time
            Awaitility.await().atMost(Duration.ofSeconds(3)).until(() -> database.standingHeld(event) == 0);
            orders.hold(event, HoldRequest.standing("bob", 1));      // the lapsed ticket goes to bob
            assertThat(payment).isNotDone();
            blocker.rollback();
        }

        assertThatThrownBy(() -> payment.orTimeout(5, TimeUnit.SECONDS).join()).isInstanceOf(CompletionException.class)
                .cause().isInstanceOfSatisfying(Refused.class, e -> assertThat(e.code()).isEqualTo(Refused.Code.HOLD_EXPIRED));
        assertThat(database.tickets(event)).isZero();
        assertThat(ledger.stats(event, null).problems()).isEmpty();
    }

    @Test
    void releasingGivesEverythingBackAndAPaidOrderCantBeReleased() {
        long event = events.create("release", 1, 2, 2).id();
        var alice = orders.hold(event, new HoldRequest("alice", List.of("A1", "A2"), 0, 2)).order().id();

        assertThat(orders.release(alice, "alice").order().status()).isEqualTo("released");
        assertThat(orders.release(alice, "alice").order().status()).as("again").isEqualTo("released");
        assertThatThrownBy(() -> orders.pay(alice, "alice")).hasMessage("This hold was released");

        var bob = orders.hold(event, new HoldRequest("bob", List.of(), 2, 2)).order();
        assertThat(bob.seats()).containsExactly("A1", "A2");
        orders.pay(bob.id(), "bob");
        assertThatThrownBy(() -> orders.release(bob.id(), "bob")).isInstanceOfSatisfying(Refused.class,
                e -> assertThat(e.code()).isEqualTo(Refused.Code.ALREADY_PAID));
    }

    private int waitingForLocks() {
        return jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'").query(Integer.class).single();
    }
}
