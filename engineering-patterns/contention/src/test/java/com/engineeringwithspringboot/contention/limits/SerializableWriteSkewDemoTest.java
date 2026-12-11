package com.engineeringwithspringboot.contention.limits;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.contention.ContentionIntegrationTest;
import com.engineeringwithspringboot.contention.Event;
import com.engineeringwithspringboot.contention.EventRepository;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 6 deep dive: write skew with no shared row at all.
 *
 * <p>The limit strategies also decrement the event's seat counter, and at SERIALIZABLE that shared row
 * aborts overlapping bookings by itself ("could not serialize access due to concurrent update"). This
 * demo removes the counter, so the only conflict is in what the two transactions <em>read</em>: each counts
 * the customer's bookings (3), then inserts one. At READ COMMITTED both commit and the customer owns 5.
 * At SERIALIZABLE, PostgreSQL's predicate locks see the read/write dependency and abort one (SQLSTATE 40001).
 */
@ContentionIntegrationTest
class SerializableWriteSkewDemoTest {

    enum Outcome { COMMITTED, SERIALIZATION_FAILURE }

    @Autowired
    EventRepository events;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void readCommittedLetsBothTabsThrough() throws Exception {
        long eventId = eventWithThreeGreedyBookings();

        var outcomes = twoTabs(eventId, TransactionDefinition.ISOLATION_READ_COMMITTED);

        assertThat(outcomes).containsExactly(Outcome.COMMITTED, Outcome.COMMITTED);
        assertThat(owned(eventId)).isEqualTo(5);
    }

    @Test
    void serializableAbortsOneTab() throws Exception {
        long eventId = eventWithThreeGreedyBookings();

        var outcomes = twoTabs(eventId, TransactionDefinition.ISOLATION_SERIALIZABLE);

        assertThat(outcomes).containsExactlyInAnyOrder(Outcome.COMMITTED, Outcome.SERIALIZATION_FAILURE);
        assertThat(owned(eventId)).isEqualTo(TicketLimit.MAX_TICKETS_PER_CUSTOMER);
    }

    private List<Outcome> twoTabs(long eventId, int isolation) throws Exception {
        var bothHaveCounted = new CyclicBarrier(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> bookIfUnderLimit(eventId, isolation, bothHaveCounted));
            var second = executor.submit(() -> bookIfUnderLimit(eventId, isolation, bothHaveCounted));
            return List.of(outcome(first), outcome(second));
        }
    }

    /** The limit check with nothing else: count, then insert. No seat counter, so no row both transactions write. */
    private Outcome bookIfUnderLimit(long eventId, int isolation, CyclicBarrier bothHaveCounted) {
        var transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(isolation);
        transaction.executeWithoutResult(status -> {
            long alreadyBought = owned(eventId);
            await(bothHaveCounted);   // both tabs have read "3" before either writes
            if (alreadyBought < TicketLimit.MAX_TICKETS_PER_CUSTOMER) {
                insertBooking(eventId);
            }
        });
        return Outcome.COMMITTED;
    }

    private long eventWithThreeGreedyBookings() {
        long eventId = events.save(new Event("write skew demo", 100)).getId();
        for (int i = 0; i < 3; i++) {
            insertBooking(eventId);
        }
        return eventId;
    }

    private void insertBooking(long eventId) {
        jdbc.sql("insert into bookings (event_id, user_id, created_at) values (:eventId, 'greedy', now())")
                .param("eventId", eventId)
                .update();
    }

    private long owned(long eventId) {
        return jdbc.sql("select count(*) from bookings where event_id = :eventId and user_id = 'greedy'")
                .param("eventId", eventId)
                .query(Long.class)
                .single();
    }

    private static Outcome outcome(Future<Outcome> future) throws InterruptedException {
        try {
            return future.get(30, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql && "40001".equals(sql.getSQLState())) {
                    System.out.println("[write-skew demo] " + sql.getMessage());
                    return Outcome.SERIALIZATION_FAILURE;
                }
            }
            throw new AssertionError("Unexpected failure", e.getCause());
        } catch (TimeoutException e) {
            throw new AssertionError("Transaction never finished", e);
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException | BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }
}
