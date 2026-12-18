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
import com.engineeringwithspringboot.showcase.contention.app.support.Transactions;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Several seats in one hold: all of them or none, also when the selections of many buyers overlap and were clicked in
 * different orders. The lesson holds one seat at a time; this is its episodes 3 and 4 put together.
 */
@FrontrowTest
class SeatsTogetherTest {

    @Autowired
    Events events;
    @Autowired
    Orders orders;
    @Autowired
    MeterRegistry meters;
    @Autowired
    JdbcClient jdbc;

    @Test
    void overlappingSelectionsAreAllOrNothingAndNeverDeadlock() {
        var database = new Database(jdbc);
        double retriesBefore = retries();
        for (int round = 0; round < 5; round++) {
            long event = events.create("overlap", 1, 8, 0).id();
            var selections = selections(100, 8);

            record Told(UUID order, List<String> seats) {
            }
            var buyers = Race.run(100, i -> new Told(
                    orders.hold(event, HoldRequest.seats("buyer-" + i, selections.get(i).toArray(String[]::new))).order().id(),
                    selections.get(i)));

            assertThat(buyers.failed()).isEmpty();
            assertThat(buyers.won()).isNotEmpty().allSatisfy(told ->
                    assertThat(database.seatsOf(told.order())).as("seats the order really has")
                            .containsExactlyInAnyOrderElementsOf(told.seats()));
            assertThat(database.orders(event)).as("a refused buyer leaves no order behind")
                    .isEqualTo(buyers.won().size());
        }
        assertThat(retries()).as("transactions that lost to a deadlock").isEqualTo(retriesBefore);
    }

    @Test
    void oneTakenSeatRefusesTheWholeSelectionAndNamesIt() {
        var database = new Database(jdbc);
        long event = events.create("row", 1, 5, 0).id();
        orders.hold(event, HoldRequest.seats("alice", "A2"));

        assertThatThrownBy(() -> orders.hold(event, HoldRequest.seats("bob", "A3", "A2", "A1")))
                .isInstanceOfSatisfying(Refused.class, refused -> {
                    assertThat(refused.code()).isEqualTo(Refused.Code.SEAT_TAKEN);
                    assertThat(refused.properties()).containsEntry("seats", List.of("A2"));
                    assertThat(refused).hasMessage("A2 was just taken");
                });

        assertThat(database.liveSeats(event, "bob")).isZero();
        orders.hold(event, HoldRequest.seats("carol", "A1", "A3"));
    }

    /** Three or four random seats out of n, in a random order: the order the buyer clicked them in. */
    private static List<List<String>> selections(int buyers, int n) {
        var random = new Random(7);
        var all = new ArrayList<String>();
        for (int i = 1; i <= n; i++) {
            all.add("A" + i);
        }
        var selections = new ArrayList<List<String>>();
        for (int i = 0; i < buyers; i++) {
            Collections.shuffle(all, random);
            selections.add(List.copyOf(all.subList(0, 3 + random.nextInt(2))));
        }
        return selections;
    }

    private double retries() {
        return meters.get(Transactions.RETRIES).counters().stream().mapToDouble(c -> c.count()).sum();
    }
}
