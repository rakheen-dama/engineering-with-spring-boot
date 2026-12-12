package com.engineeringwithspringboot.cassandra.seats;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Race;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 6: 50 buyers ask for the same seat at once; exactly one is told yes, and the table names that one. */
@CassandraIntegrationTest
public abstract class SeatHoldsContractTest {

    static final int BUYERS = 50;

    @Autowired Map<String, SeatHolds> strategies;
    @Autowired Cql cql;

    protected abstract String strategy();

    SeatHolds holds() {
        return strategies.get(strategy());
    }

    @Test
    void theHolderAskingAgainStillHoldsItAndNobodyElseGetsIt() {
        long event = Ids.fresh();
        assertThat(holds().hold(event, "B-7", 7)).as("buyer 7, first ask").isTrue();
        assertThat(holds().hold(event, "B-7", 7)).as("buyer 7 asks again").isTrue();
        assertThat(holds().hold(event, "B-7", 8)).as("buyer 8").isFalse();
        assertThat(holds().holder(event, "B-7")).hasValue(7);
    }

    @Test
    void exactlyOneBuyerHoldsTheSeat() throws Exception {
        long event = Ids.fresh();
        var toldYes = new CopyOnWriteArrayList<Long>();

        Race.run(BUYERS, buyer -> {
            if (holds().hold(event, "A-12", buyer)) toldYes.add((long) buyer);
        });

        var stored = holds().holder(event, "A-12");
        assertThat(stored).as("the seat's holder in the table").isPresent();
        assertThat(toldYes)
                .as("buyers told the seat is theirs, of %d; the table names buyer %d", BUYERS, stored.getAsLong())
                .isEqualTo(List.of(stored.getAsLong()));
    }
}
