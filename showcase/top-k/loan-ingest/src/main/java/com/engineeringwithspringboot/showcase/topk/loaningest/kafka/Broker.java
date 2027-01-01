package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.OutageLog;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Looks every second whether Kafka answers for the topic of loans. The first time it does, the producers are opened, not earlier:
 * a batch onto a topic that has just been made can leave an idempotent producer stuck. Readiness' {@code kafka}: every partition
 * answers and the producers are open. It tells what the last look found and never waits for Kafka.
 */
@Component("kafkaHealthIndicator")
class Broker implements HealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(Broker.class);

    private final Topic topic;
    private final Producers producers;
    private final OutageLog outage;
    private final AtomicReference<Throwable> inDoubt = new AtomicReference<>();
    private volatile boolean answering;

    Broker(Topic topic, Producers producers, OutageLog kafkaOutage) {
        this.topic = topic;
        this.producers = producers;
        this.outage = kafkaOutage;
    }

    @Scheduled(fixedDelay = 1_000)
    void look() {
        try {
            topic.answers();
            answering = true;
            sayWhatIsInDoubt();
            producers.openAll();
            if (producers.allOpen()) {                        // not before: one that is still being opened would report the same outage again
                outage.answered();
            }
        } catch (ExecutionException | KafkaException e) {
            answering = false;
            inDoubt.set(null);
            outage.failed(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** A request may not have been recorded. If that is because Kafka is away, the next look says so, once for all of them. */
    void inDoubt(Throwable why) {
        if (!outage.away()) {
            inDoubt.set(why);
        }
    }

    private void sayWhatIsInDoubt() {
        var why = inDoubt.getAndSet(null);
        if (why != null) {
            log.warn("requests may not have been recorded, though Kafka answers ({}: {})", why.getClass().getSimpleName(), why.getMessage());
        }
    }

    @Override
    public Health health() {
        return answering && producers.ready() ? Health.up().build() : Health.down().build();
    }
}
