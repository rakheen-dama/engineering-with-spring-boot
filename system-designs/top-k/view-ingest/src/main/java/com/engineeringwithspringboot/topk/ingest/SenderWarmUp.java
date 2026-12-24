package com.engineeringwithspringboot.topk.ingest;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Starts the Kafka producer before the web server takes requests (an earlier phase). A producer's first use fetches
 * the topic's metadata and, with transactions, registers its transactional id; each has {@code max.block.ms} (1 s).
 * Without this the first player pays for that, and gets a 503 when it takes longer.
 */
@Component
class SenderWarmUp implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SenderWarmUp.class);
    private static final Duration AT_MOST = Duration.ofSeconds(10);
    private static final Duration PAUSE = Duration.ofMillis(100);

    private final ViewSender sender;
    private volatile boolean running;

    SenderWarmUp(ViewSender sender) {
        this.sender = sender;
    }

    /** With Kafka down the service still starts and answers 503, as it does when Kafka goes down later. */
    @Override
    public void start() {
        long giveUp = System.nanoTime() + AT_MOST.toNanos();
        while (!running) {
            try {
                sender.warmUp();
                running = true;
            } catch (RuntimeException e) {
                if (System.nanoTime() >= giveUp) {
                    log.warn("no Kafka producer yet; the first requests may be answered 503", e);
                    running = true;
                } else {
                    pause();
                }
            }
        }
    }

    private static void pause() {
        try {
            Thread.sleep(PAUSE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return 0;
    }
}
