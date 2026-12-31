package com.engineeringwithspringboot.showcase.topk.desks.handingin;

import com.engineeringwithspringboot.showcase.topk.desks.DesksProperties;
import com.engineeringwithspringboot.showcase.topk.desks.OnlyInTheDemo;
import com.engineeringwithspringboot.showcase.topk.desks.books.Books;
import com.engineeringwithspringboot.showcase.topk.desks.books.BooksLog;
import com.engineeringwithspringboot.showcase.topk.desks.books.Reach;
import com.engineeringwithspringboot.showcase.topk.desks.books.Sealed;
import com.engineeringwithspringboot.showcase.topk.desks.support.OutageLog;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * All the desks, each on a thread of its own ({@link Desk}), and what holds for all of them: the switches, and whether anybody
 * may begin with a request that was never sent. Comparing the books forbids that, so that they stand still.
 */
@OnlyInTheDemo
@Component
public class Desks implements SmartLifecycle {

    private static final Duration GOODBYE = Duration.ofSeconds(3);

    private final Map<String, Desk> desks = new ConcurrentHashMap<>();
    private final Map<String, Thread> threads = new TreeMap<>();
    private final Switches switches;
    private final Books books;
    private final ReentrantReadWriteLock beginning = new ReentrantReadWriteLock(true);
    private boolean still;                                     // nobody begins with a new request
    private final AtomicInteger underWay = new AtomicInteger();
    private final AtomicInteger repeated = new AtomicInteger();
    private volatile boolean running;

    final Dueslip dueslip;
    final BooksLog booksLog;
    final OutageLog dueslipLog = new OutageLog(LoggerFactory.getLogger(Desks.class), "Dueslip");
    final Duration retryFirst;
    final Duration retryMost;

    Desks(Switches switches, Books books, Dueslip dueslip, BooksLog booksLog, DesksProperties properties) {
        this.switches = switches;
        this.books = books;
        this.dueslip = dueslip;
        this.booksLog = booksLog;
        this.retryFirst = properties.retryFirst();
        this.retryMost = properties.retryMost();
    }

    /** These have something to hand in. */
    public void tell(Collection<String> deskIds) {
        deskIds.forEach(id -> {
            var desk = desks.get(id);
            if (desk != null) {
                desk.tell();
            }
        });
    }

    public Reach reach() {
        return switches.state().reach();
    }

    public Switches.State state() {
        return switches.state();
    }

    /** Reconnected, everybody begins at the same moment. */
    public void line(boolean cut) {
        switches.line(cut);
        tell(desks.keySet());
    }

    public void van(boolean outOfReach) {
        switches.van(outOfReach);
        tell(desks.keySet());
    }

    public void loseAnswers(int more) {
        switches.loseAnswers(more);
    }

    /** Requests that were sent more than once, since the start. */
    public int repeated() {
        return repeated.get();
    }

    /** Requests that are being sent at this moment. */
    public int underWay() {
        return underWay.get();
    }

    /** Once this returns, no request is sent that wasn't sent before. */
    public void standStill() {
        beginning.writeLock().lock();
        try {
            still = true;
        } finally {
            beginning.writeLock().unlock();
        }
    }

    public void goOn() {
        beginning.writeLock().lock();
        try {
            still = false;
        } finally {
            beginning.writeLock().unlock();
        }
        tell(desks.keySet());
    }

    /** The next request of a desk, noted as sent in the books before this lets anybody stand still. */
    Optional<Sealed> next(String deskId) {
        beginning.readLock().lock();
        try {
            return books.next(deskId, reach(), !still);
        } finally {
            beginning.readLock().unlock();
        }
    }

    void begun(int tries) {
        underWay.incrementAndGet();
        if (tries == 2) {
            repeated.incrementAndGet();
        }
    }

    void ended() {
        underWay.decrementAndGet();
    }

    @Override
    public void start() {
        running = true;
        Reach.DESKS.forEach(id -> {
            var desk = new Desk(id, this, switches, books);
            desks.put(id, desk);
            threads.put(id, Thread.ofVirtual().name(id).start(desk));
        });
    }

    /** What is under way may still get its answer. What gets none is sent again after the next start. */
    @Override
    public void stop() {
        running = false;
        switches.close();
        tell(desks.keySet());
        long until = System.nanoTime() + GOODBYE.toNanos();
        try {
            for (var thread : threads.values()) {
                thread.join(Duration.ofNanos(Math.max(1, until - System.nanoTime())));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        threads.values().forEach(Thread::interrupt);
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
