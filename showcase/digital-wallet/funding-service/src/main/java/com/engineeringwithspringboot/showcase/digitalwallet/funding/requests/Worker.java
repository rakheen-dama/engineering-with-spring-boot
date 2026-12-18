package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.PollLog;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.TraceContexts;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Finds out how top-ups and cash-outs ended. One thread claims rows whose {@code next_check_at} has come, as many as there
 * are free workers for, and each gets a round on a virtual thread. A claim puts the next check off and commits before
 * anything is asked, so no database connection waits for the network, a slow answer delays nobody else, and a row whose
 * process died comes back by itself. While more is due than there are free workers, the next is handed out as soon as one is
 * free: after an outage hundreds are. Any number of instances may do this.
 */
@Component
class Worker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Worker.class);
    private static final Duration GRACE = Duration.ofSeconds(20);      // within timeout-per-shutdown-phase

    private final Requests requests;
    private final List<Settling> settlings;
    private final TraceContexts traces;
    private final Duration pollInterval;
    private final Semaphore free;
    private final PollLog polls = new PollLog(log, "settling");
    private int turn;                                   // the poller's own
    private volatile ScheduledExecutorService poller;
    private volatile ExecutorService rounds;

    Worker(Requests requests, List<Settling> settlings, TraceContexts traces, FundingProperties properties) {
        this.requests = requests;
        this.settlings = settlings;
        this.traces = traces;
        this.pollInterval = properties.settle().pollInterval();
        this.free = new Semaphore(properties.settle().workers());
    }

    private void poll() {
        try {
            polls.poll(this::handOutAllThatIsDue);
        } catch (RuntimeException e) {
            log.error("due top-ups and cash-outs could not be claimed; trying again at the next poll", e);
        }
    }

    private void handOutAllThatIsDue() {
        while (handOut() && !stopping()) {
            awaitAFreeWorker();
        }
    }

    private boolean stopping() {
        var current = poller;
        return current == null || current.isShutdown();
    }

    /** Returns when one is free, or after a poll interval without one. */
    private void awaitAFreeWorker() {
        try {
            if (free.tryAcquire(pollInterval.toMillis(), TimeUnit.MILLISECONDS)) {
                free.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The kinds take turns at being first: the first may take every free worker. True: there may be more. */
    private boolean handOut() {
        if (free.availablePermits() > 0) {
            turn++;
        }
        boolean more = false;
        for (int i = 0; i < settlings.size(); i++) {
            var settling = settlings.get(Math.floorMod(turn + i, settlings.size()));
            int capacity = free.availablePermits();
            if (capacity == 0) {
                return true;
            }
            var claims = requests.claim(settling.kind(), capacity);
            more |= claims.size() == capacity;
            for (var claim : claims) {
                free.acquireUninterruptibly();
                rounds.execute(() -> round(settling, claim));
            }
        }
        return more;
    }

    private void round(Settling settling, Requests.Claim claim) {
        var request = claim.request();
        try {
            traces.continueTrace(request.traceparent(), "settle " + request.id().substring(0, 2),
                    () -> settling.round(claim));
        } catch (RuntimeException e) {
            if (DatabaseErrors.unavailable(e) || DatabaseErrors.tooSlow(e)) {
                log.warn("{}: the database went away during the round; the next one does it again", request.id());
            } else {
                log.error("{}: the round failed; the next one does it again", request.id(), e);
            }
        } finally {
            free.release();
        }
    }

    @Override
    public synchronized void start() {
        rounds = Executors.newVirtualThreadPerTaskExecutor();
        poller = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("settling").daemon().factory());
        poller.scheduleWithFixedDelay(this::poll, 0, pollInterval.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Claiming stops first. A round that isn't over after {@link #GRACE} is interrupted, and done again elsewhere. */
    @Override
    public synchronized void stop() {
        if (poller == null) {
            return;
        }
        poller.shutdown();
        try {
            poller.awaitTermination(2, TimeUnit.SECONDS);
            rounds.shutdown();
            if (!rounds.awaitTermination(GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                rounds.shutdownNow();
            }
        } catch (InterruptedException e) {
            rounds.shutdownNow();
            Thread.currentThread().interrupt();
        }
        poller = null;
    }

    @Override
    public boolean isRunning() {
        return poller != null;
    }
}
