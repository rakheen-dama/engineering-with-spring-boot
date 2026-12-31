package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.OutageLog;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.common.KafkaException;
import org.springframework.context.SmartLifecycle;

/**
 * This instance's Kafka producers, a fixed number with names that stay the same (contracts/events.md). A producer that opens
 * makes Kafka end whatever the last one with its name left open: a predecessor's transaction, behind which nobody's loans are
 * counted.
 *
 * <p>One request uses one producer at a time, and those that wait get one in the order they came. A producer whose transaction
 * ended in doubt is closed and opened again by a thread of its own: no request waits for that.
 */
class Producers implements SmartLifecycle {

    /** Opens the producer with this name, or throws if Kafka doesn't answer in time. */
    interface Opener {
        Producer<String, String> open(String transactionalId);
    }

    record Named(String transactionalId, Producer<String, String> producer) {
    }

    private static final long PAUSE = TimeUnit.SECONDS.toNanos(1);
    private static final Duration CLOSING = Duration.ofSeconds(1);

    private final Opener opener;
    private final List<String> names;
    private final OutageLog outage;

    private final ReentrantLock lock = new ReentrantLock();             // for everything below
    private final ArrayDeque<Named> free = new ArrayDeque<>();
    private final ArrayDeque<CompletableFuture<Named>> waiting = new ArrayDeque<>();      // empty while one is free
    private int open;                                                   // free or in use
    private long committed;
    private boolean opening;
    private boolean allWereOpen;
    private boolean stopped;

    Producers(Opener opener, List<String> names, OutageLog outage) {
        this.opener = opener;
        this.names = names;
        this.outage = outage;
    }

    /** All of them, side by side, each until it works. Only the first call does anything. */
    void openAll() {
        lock.lock();
        try {
            if (opening || stopped) {
                return;
            }
            opening = true;
        } finally {
            lock.unlock();
        }
        names.forEach(name -> Thread.startVirtualThread(() -> openUntilItWorks(name)));
    }

    /** Whether a request can get one: all were open once, and some are now. */
    boolean ready() {
        lock.lock();
        try {
            return allWereOpen && open > 0;
        } finally {
            lock.unlock();
        }
    }

    boolean allOpen() {
        return open() == names.size();
    }

    int open() {
        lock.lock();
        try {
            return open;
        } finally {
            lock.unlock();
        }
    }

    int waiting() {
        lock.lock();
        try {
            return waiting.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * The next free one, for whoever has waited longest.
     *
     * @throws Refused {@code busy} if none was free in time though others were done with theirs; {@code not-recorded} if none was
     *         because Kafka isn't answering
     */
    Named take(Duration atMost) {
        var mine = new CompletableFuture<Named>();
        long committedBefore;
        lock.lock();
        try {
            if (open == 0) {
                throw new Refused(Code.NOT_RECORDED);
            }
            if (!free.isEmpty()) {
                return free.poll();
            }
            waiting.add(mine);
            committedBefore = committed;
        } finally {
            lock.unlock();
        }
        Named given;
        try {
            given = mine.get(atMost.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            given = leave(mine, committedBefore);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            given = leave(mine, committedBefore);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        }
        if (given == null) {
            throw new Refused(Code.NOT_RECORDED);                       // the last open one broke
        }
        return given;
    }

    /** Its time is over, unless it was given one at the last moment. */
    private Named leave(CompletableFuture<Named> mine, long committedBefore) {
        lock.lock();
        try {
            if (waiting.remove(mine)) {
                throw new Refused(committed > committedBefore ? Code.BUSY : Code.NOT_RECORDED);
            }
        } finally {
            lock.unlock();
        }
        return mine.join();
    }

    /** Its transaction is committed. */
    void giveBack(Named named) {
        lock.lock();
        try {
            committed++;
            handOn(named);
        } finally {
            lock.unlock();
        }
    }

    /** Its transaction ended in doubt. Opened again, it has none: Kafka has finished it or taken it back by then. */
    void broken(Named named) {
        lock.lock();
        try {
            open--;
            if (open == 0) {
                waiting.forEach(one -> one.complete(null));
                waiting.clear();
            }
        } finally {
            lock.unlock();
        }
        Thread.startVirtualThread(() -> {
            close(named, Duration.ZERO);
            openUntilItWorks(named.transactionalId());
        });
    }

    private void openUntilItWorks(String name) {
        while (!isStopped()) {
            long began = System.nanoTime();
            try {
                opened(new Named(name, opener.open(name)));
                return;
            } catch (KafkaException e) {
                outage.failed(e);
            }
            pauseUntil(began + PAUSE);
        }
    }

    private void opened(Named named) {
        lock.lock();
        try {
            open++;
            allWereOpen |= open == names.size();
            handOn(named);
        } finally {
            lock.unlock();
        }
    }

    /** To whoever has waited longest. */
    private void handOn(Named named) {
        if (stopped) {
            Thread.startVirtualThread(() -> close(named, CLOSING));
            return;
        }
        var next = waiting.poll();
        if (next == null) {
            free.add(named);
        } else {
            next.complete(named);
        }
    }

    private static void close(Named named, Duration atMost) {
        try {
            named.producer().close(atMost);
        } catch (KafkaException e) {
            // it is gone either way
        }
    }

    private static void pauseUntil(long time) {
        try {
            TimeUnit.NANOSECONDS.sleep(time - System.nanoTime());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean isStopped() {
        lock.lock();
        try {
            return stopped;
        } finally {
            lock.unlock();
        }
    }

    /** Nothing: {@link Broker} opens them once Kafka answers, and no start waits for Kafka. */
    @Override
    public void start() {
    }

    /** After the web server, which has answered its last request by then. */
    @Override
    public void stop() {
        List<Named> last;
        lock.lock();
        try {
            stopped = true;
            last = new ArrayList<>(free);
            free.clear();
        } finally {
            lock.unlock();
        }
        var closing = last.stream().map(named -> Thread.startVirtualThread(() -> close(named, CLOSING))).toList();
        for (var one : closing) {
            try {
                one.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @Override
    public boolean isRunning() {
        return !isStopped();
    }

    @Override
    public int getPhase() {
        return 0;
    }
}
