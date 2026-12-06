package com.engineeringwithspringboot.contention.seats;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.contention.ContentionIntegrationTest;
import com.engineeringwithspringboot.contention.support.ConcurrencyErrors;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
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
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 4 deep dive: two transactions lock the same two rows in opposite orders.
 * Each holds one lock and waits for the other - PostgreSQL detects the cycle and
 * kills one of them (SQLSTATE 40P01). Lock in a consistent order and it can't happen.
 */
@ContentionIntegrationTest
class DeadlockDemoTest {

    enum Outcome { COMMITTED, DEADLOCK_VICTIM }

    @Autowired
    SeatedEvents seatedEvents;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void oppositeLockOrderDeadlocks() throws Exception {
        var seats = twoSeats();
        long a = seats.get(0).id();
        long b = seats.get(1).id();
        var bothHoldTheirFirstLock = new CyclicBarrier(2);
        Runnable waitForTheOther = () -> await(bothHoldTheirFirstLock);

        List<Outcome> outcomes;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> lockBoth(a, b, waitForTheOther));    // a then b
            var second = executor.submit(() -> lockBoth(b, a, waitForTheOther));   // b then a
            outcomes = List.of(outcome(first), outcome(second));
        }

        assertThat(outcomes).containsExactlyInAnyOrder(Outcome.COMMITTED, Outcome.DEADLOCK_VICTIM);
    }

    @Test
    void consistentLockOrderNeverDeadlocks() throws Exception {
        var seats = twoSeats();
        long low = Math.min(seats.get(0).id(), seats.get(1).id());
        long high = Math.max(seats.get(0).id(), seats.get(1).id());
        var firstHasItsLock = new CountDownLatch(1);

        List<Outcome> outcomes;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> lockBoth(low, high, () -> {
                firstHasItsLock.countDown();
                sleep(200);   // give the second transaction time to queue behind us
            }));
            var second = executor.submit(() -> {
                firstHasItsLock.await();
                return lockBoth(low, high, () -> { });   // same order: waits, then proceeds
            });
            outcomes = List.of(outcome(first), outcome(second));
        }

        assertThat(outcomes).containsExactly(Outcome.COMMITTED, Outcome.COMMITTED);
    }

    private List<SeatRef> twoSeats() {
        long eventId = seatedEvents.create("deadlock demo", 1, 2).getId();
        return seatedEvents.seats(eventId);
    }

    private Outcome lockBoth(long firstSeat, long secondSeat, Runnable afterFirstLock) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            lock(firstSeat);
            afterFirstLock.run();
            lock(secondSeat);
        });
        return Outcome.COMMITTED;
    }

    private void lock(long seatId) {
        jdbc.sql("select id from seats where id = :seatId for update")
                .param("seatId", seatId)
                .query(Long.class)
                .single();
    }

    private static Outcome outcome(Future<Outcome> future) throws InterruptedException {
        try {
            return future.get(30, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (ConcurrencyErrors.isDeadlock(e.getCause())) {
                return Outcome.DEADLOCK_VICTIM;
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

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
