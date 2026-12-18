package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.PollLog;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * One thread claims what is due, as much as there are free workers for, and each delivery gets a virtual thread for its
 * attempt.
 * <p>
 * Shutdown: claiming stops first, then attempts under way get as long as one can take. What is still running after
 * that is interrupted, and its lease brings it back.
 */
@Component
public class Workers implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Workers.class);

    private final Deliveries deliveries;
    private final Attempts attempts;
    private final Duration pollInterval;
    private final Duration grace;
    private final Semaphore free;
    private final PollLog polls = new PollLog(log, "deliveries");
    private final AtomicBoolean woken = new AtomicBoolean();
    private volatile ScheduledExecutorService poller;
    private volatile ExecutorService running;

    Workers(Deliveries deliveries, Attempts attempts, WebhooksProperties properties) {
        this.deliveries = deliveries;
        this.attempts = attempts;
        this.pollInterval = properties.pollInterval();
        this.grace = properties.timeout().plusSeconds(5);       // the attempt, and recording it
        this.free = new Semaphore(properties.workers());
    }

    /** Looks for work now rather than at the next poll. */
    public void wake() {
        var p = poller;
        if (p != null && woken.compareAndSet(false, true)) {
            try {
                p.execute(this::claimDue);
            } catch (RejectedExecutionException e) {
                woken.set(false);                               // stopping: another instance's poll finds the work
            }
        }
    }

    private void claimDue() {
        woken.set(false);
        try {
            polls.poll(this::handOut);
        } catch (RuntimeException e) {
            log.warn("deliveries could not be claimed; trying again at the next poll", e);
        }
    }

    private void handOut() {
        deliveries.releaseExpired();
        int capacity = free.availablePermits();
        if (capacity == 0) {
            return;
        }
        for (var claimed : deliveries.claim(capacity)) {
            free.acquireUninterruptibly();
            running.execute(() -> attempt(claimed));
        }
    }

    private void attempt(Claimed claimed) {
        try {
            attempts.run(claimed);
        } catch (RuntimeException e) {
            log.warn("delivery {}: attempt {} was not recorded; its lease brings it back", claimed.id(),
                    claimed.attempt(), e);
        } finally {
            free.release();
            wake();                                             // its endpoint may have more waiting
        }
    }

    @Override
    public synchronized void start() {
        running = Executors.newVirtualThreadPerTaskExecutor();
        poller = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("webhook-poller").daemon().factory());
        poller.scheduleWithFixedDelay(this::claimDue, 0, pollInterval.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void stop() {
        var p = poller;
        if (p == null) {
            return;
        }
        poller = null;
        p.shutdown();
        try {
            p.awaitTermination(5, TimeUnit.SECONDS);            // a claim in progress hands out what it claimed
            running.shutdown();
            if (!running.awaitTermination(grace.toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("attempts still under way after {} s; their leases bring them back", grace.toSeconds());
                running.shutdownNow();
            }
        } catch (InterruptedException e) {
            running.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return poller != null;
    }
}
