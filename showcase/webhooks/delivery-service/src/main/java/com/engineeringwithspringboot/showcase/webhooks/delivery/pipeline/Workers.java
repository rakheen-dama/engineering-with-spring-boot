package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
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
 * The workers: one poller thread claims due deliveries (as many as there are free workers) and hands each to a
 * virtual thread that makes the attempt. They make every attempt, first and retries: the Kafka consumer only records
 * deliveries (lesson episode 4), so a slow merchant ties up at most {@code concurrency-per-endpoint} workers.
 * <p>
 * Shutdown: claiming stops first, attempts in flight get {@code shutdown-grace} to finish and be recorded; anything
 * still running after that is interrupted, and its lease brings the delivery back on another instance.
 */
@Component
public class Workers implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Workers.class);

    private final Deliveries deliveries;
    private final Attempts attempts;
    private final DeliveryProperties properties;
    private final Semaphore free;
    private volatile ScheduledExecutorService poller;
    private ExecutorService running;

    Workers(Deliveries deliveries, Attempts attempts, DeliveryProperties properties) {
        this.deliveries = deliveries;
        this.attempts = attempts;
        this.properties = properties;
        this.free = new Semaphore(properties.workers());
    }

    /** Look for work now rather than at the next poll (after a fan-out). */
    public void wake() {
        var p = poller;
        if (p != null && !p.isShutdown()) {
            try {
                p.execute(this::drain);
            } catch (RuntimeException e) {
                // shutting down: the next instance's poll finds the work
            }
        }
    }

    private void drain() {
        try {
            int capacity = free.availablePermits();
            if (capacity == 0) {
                return;
            }
            for (var delivery : deliveries.claim(capacity)) {
                free.acquireUninterruptibly();
                running.submit(() -> {
                    try {
                        attempts.run(delivery);
                    } catch (RuntimeException e) {
                        log.warn("attempt of delivery {} not recorded; its lease will bring it back", delivery.id(), e);
                    } finally {
                        free.release();
                    }
                });
            }
        } catch (RuntimeException e) {
            log.warn("claiming deliveries failed", e);
        }
    }

    @Override
    public void start() {
        running = Executors.newVirtualThreadPerTaskExecutor();
        poller = Executors.newSingleThreadScheduledExecutor(
                r -> Thread.ofPlatform().name("delivery-poller").daemon().unstarted(r));
        poller.scheduleWithFixedDelay(this::drain, 0, properties.pollIntervalMs(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        var p = poller;
        poller = null;
        p.shutdown();
        try {
            p.awaitTermination(5, TimeUnit.SECONDS);       // a claim in progress hands out what it claimed
            running.shutdown();
            if (!running.awaitTermination(properties.shutdownGrace().toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("attempts still in flight after {}; their leases will bring them back",
                        properties.shutdownGrace());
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
