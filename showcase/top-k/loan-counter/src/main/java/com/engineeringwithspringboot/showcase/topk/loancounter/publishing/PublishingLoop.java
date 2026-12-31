package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.ShardNotReady;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.OutageLog;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Publishes every 2 s, whatever happened to the round before. A thread of its own and not a scheduled task: those leave traces. */
@Component
class PublishingLoop implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PublishingLoop.class);
    private static final Duration LAST_ROUND = Duration.ofSeconds(10);

    private final Publisher publisher;
    private final Duration every;
    private final Timer took;
    private final OutageLog outage = new OutageLog(log, "what a publication needs");
    private volatile CountDownLatch stopped;
    private Thread thread;

    PublishingLoop(Publisher publisher, CounterProperties properties, MeterRegistry meters) {
        this.publisher = publisher;
        this.every = properties.publishEvery();
        this.took = Timer.builder("counter.publication").description("One publication, from its lock to Kafka's last answer").register(meters);
    }

    @Override
    public void start() {
        stopped = new CountDownLatch(1);
        thread = Thread.ofVirtual().name("publishing").start(this::run);
    }

    private void run() {
        try {
            long began;
            do {
                began = System.nanoTime();
                round();
            } while (!stopped.await(every.toNanos() - (System.nanoTime() - began), TimeUnit.NANOSECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void round() {
        long began = System.nanoTime();
        try {
            if (publisher.publish()) {
                took.record(System.nanoTime() - began, TimeUnit.NANOSECONDS);
            }
            outage.answered();
        } catch (ShardNotReady e) {
            log.debug("nothing is published yet: {}", e.getMessage());         // Shards has said why
        } catch (RuntimeException e) {
            outage.failed(e);
        }
    }

    /** Lets the round that is under way end. */
    @Override
    public void stop() {
        stopped.countDown();
        try {
            if (!thread.join(LAST_ROUND)) {
                thread.interrupt();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return thread != null && thread.isAlive();
    }
}
