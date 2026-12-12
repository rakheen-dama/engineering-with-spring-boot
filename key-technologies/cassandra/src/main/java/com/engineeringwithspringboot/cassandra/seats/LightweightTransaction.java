package com.engineeringwithspringboot.cassandra.seats;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;
import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.SERIAL;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.servererrors.ReadTimeoutException;
import com.datastax.oss.driver.api.core.servererrors.WriteTimeoutException;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.OptionalLong;
import org.springframework.stereotype.Component;

/**
 * Episode 6: {@code INSERT ... IF NOT EXISTS}, a lightweight transaction. The replicas run a round of Paxos on
 * the partition: the coordinator takes a ballot, reads the current row, and proposes the insert only if the
 * condition still holds, so concurrent buyers are put in one order and exactly one sees {@code [applied] = true}.
 * The price is several round trips between the replicas instead of one write, so LWTs are for the few writes that
 * must not race, not for every write. Reads of the seat use SERIAL, so they see a hold whose Paxos round is in
 * flight.
 *
 * <p>Under contention (many buyers, one seat) rounds collide and some time out: "Cassandra timeout during CAS
 * write query at consistency SERIAL". That outcome is <em>unknown</em>: the proposal may still be committed.
 * So a timed-out buyer doesn't retry blindly or give up; it reads the seat at SERIAL, which finishes any round in
 * flight, and holds the seat if and only if the row names them.
 */
@Component("lwt")
class LightweightTransaction implements SeatHolds {

    private final Cql cql;
    private final PreparedStatement insert;
    private final PreparedStatement select;

    LightweightTransaction(Cql cql) {
        this.cql = cql;
        this.insert = cql.prepare("INSERT INTO tickets.seat_holds (event_id, seat, holder) VALUES (?, ?, ?) IF NOT EXISTS");
        this.select = cql.prepare("SELECT holder FROM tickets.seat_holds WHERE event_id = ? AND seat = ?");
    }

    @Override
    public boolean hold(long eventId, String seat, long buyer) {
        for (int attempt = 1; ; attempt++) {
            try {
                var row = cql.execute(insert.bind(eventId, seat, buyer)
                                .setSerialConsistencyLevel(SERIAL)  // the Paxos round: a majority of the replicas
                                .setConsistencyLevel(QUORUM))       // the commit that follows it
                        .one();
                // Not applied: the row was there, and Cassandra returns it. The holder may be asking again.
                return row.getBoolean("[applied]") || row.getLong("holder") == buyer;
            } catch (WriteTimeoutException e) {
                // Any timeout during the round, not only WriteType.CAS: a timeout in the commit phase (the winner is
                // already decided) is reported as SIMPLE under protocol V5 (StorageProxy.commitPaxos).
                var holder = holder(eventId, seat);
                if (holder.isPresent()) return holder.getAsLong() == buyer;
                // Nobody holds it: the round timed out before proposing anything (prepare). Ask again.
                if (attempt == 3) throw e;
            }
        }
    }

    /**
     * A SERIAL read: it runs a Paxos round of its own, which completes any round still in flight, so it sees every
     * hold that will ever commit. Being a Paxos round, it can time out under the same contention (as a read timeout,
     * or as a CAS write timeout in its prepare phase); a read changes nothing, so it is safe to repeat.
     */
    @Override
    public OptionalLong holder(long eventId, String seat) {
        for (int attempt = 1; ; attempt++) {
            try {
                var row = cql.execute(select.bind(eventId, seat).setConsistencyLevel(SERIAL)).one();
                return row == null ? OptionalLong.empty() : OptionalLong.of(row.getLong("holder"));
            } catch (ReadTimeoutException | WriteTimeoutException e) {
                if (attempt == 10) throw e;
            }
        }
    }
}
