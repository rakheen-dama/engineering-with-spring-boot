package com.engineeringwithspringboot.contention.strategy;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingStrategy;
import com.engineeringwithspringboot.contention.EventNotFoundException;
import com.engineeringwithspringboot.contention.support.BookingSql;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 8: when everyone wants the same row, stop competing for it.
 *
 * <p>Every booking for an event goes to that event's single writer thread.
 * With exactly one writer there is no race, so even the naive read-check-write
 * inside {@link #readCheckWrite} is correct here.
 *
 * <p>Trade-off: one event can never go faster than one worker. And this version
 * only works inside one JVM. Across several app instances you need a shared
 * queue partitioned by event id (e.g. a Kafka topic keyed by event), which is a
 * natural follow-up episode.
 */
@Component("queue")
public class QueueBookingStrategy implements BookingStrategy, DisposableBean {

    private static final long MAX_WAIT_SECONDS = 30;

    // One worker per event. Never evicted - fine for a demo, not for production.
    private final ConcurrentMap<Long, ExecutorService> workers = new ConcurrentHashMap<>();
    private final JdbcClient jdbc;
    private final BookingSql bookings;
    private final TransactionTemplate transaction;

    public QueueBookingStrategy(JdbcClient jdbc, BookingSql bookings, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.bookings = bookings;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public BookingResult book(long eventId, String userId) {
        var worker = workers.computeIfAbsent(eventId, QueueBookingStrategy::newWorker);
        Callable<BookingResult> job = () -> transaction.execute(status -> readCheckWrite(eventId, userId));
        Future<BookingResult> result = worker.submit(job);
        try {
            return result.get(MAX_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for booking queue", e);
        } catch (TimeoutException e) {
            result.cancel(true);
            throw new IllegalStateException("Booking queue for event %d is backed up".formatted(eventId), e);
        }
    }

    /** Deliberately the naive algorithm. It's safe only because one thread runs it per event. */
    private BookingResult readCheckWrite(long eventId, String userId) {
        int available = jdbc.sql("select available_seats from events where id = :eventId")
                .param("eventId", eventId)
                .query(Integer.class)
                .optional()
                .orElseThrow(() -> new EventNotFoundException(eventId));
        if (available <= 0) {
            return BookingResult.soldOut();
        }
        jdbc.sql("update events set available_seats = :remaining where id = :eventId")
                .param("remaining", available - 1)
                .param("eventId", eventId)
                .update();
        return BookingResult.booked(bookings.insertBooking(eventId, userId));
    }

    private static ExecutorService newWorker(long eventId) {
        return Executors.newSingleThreadExecutor(Thread.ofVirtual().name("booking-writer-event-" + eventId).factory());
    }

    @Override
    public void destroy() {
        workers.values().forEach(ExecutorService::shutdownNow);
    }
}
