package com.engineeringwithspringboot.webhooks.delivery.pipeline;

import com.engineeringwithspringboot.webhooks.delivery.DeliveryProperties;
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
 * virtual thread that makes the attempt. They make every retry, and in the staged pipeline every first attempt.
 */
@Component
class Workers implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Workers.class);

    private final Deliveries deliveries;
    private final Attempts attempts;
    private final DeliveryProperties properties;
    private final Semaphore free;
    private ScheduledExecutorService poller;
    private ExecutorService running;

    Workers(Deliveries deliveries, Attempts attempts, DeliveryProperties properties) {
        this.deliveries = deliveries;
        this.attempts = attempts;
        this.properties = properties;
        this.free = new Semaphore(properties.workers());
    }

    /** Look for work now rather than at the next poll (after a fan-out). */
    void wake() {
        var p = poller;
        if (p != null && !p.isShutdown()) {
            p.execute(this::drain);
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
        poller = Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().name("delivery-poller").daemon().unstarted(r));
        poller.scheduleWithFixedDelay(this::drain, 0, properties.pollIntervalMs(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        poller.shutdownNow();
        running.shutdownNow();
        try {
            running.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        poller = null;
    }

    @Override
    public boolean isRunning() {
        return poller != null;
    }
}
