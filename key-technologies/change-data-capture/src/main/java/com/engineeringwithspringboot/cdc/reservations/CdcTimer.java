package com.engineeringwithspringboot.cdc.reservations;

import com.engineeringwithspringboot.cdc.Change;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * ❌ Watch the reservations table; when a reservation is inserted, start a timer that releases it at
 * {@code expires_at}. The timer lives in this process's memory, and Kafka has already recorded the insert as
 * consumed, so after a restart nothing remembers it: the stock stays held forever. Making the timer durable
 * means storing it, recovering it and retrying it: a job system, built around a row change.
 */
@Component("cdc-timer")
class CdcTimer implements ReservationExpiry {

    static final String GROUP = "reservations-cdc-timer";

    private final Inventory inventory;
    private volatile ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor();

    CdcTimer(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public long reserve(String sku, int qty, Duration hold) {
        return inventory.reserve("cdc-timer", sku, qty, hold);
    }

    @KafkaListener(id = GROUP, groupId = GROUP, topics = "shop.public.reservations")
    void on(ConsumerRecord<String, String> record) {
        if (record.value() == null) return;
        var change = Change.parse(record.value());
        if (!"c".equals(change.op()) || !"cdc-timer".equals(change.after().path("strategy").asString())) return;
        long id = change.after().path("id").asLong();
        var expiresAt = Instant.parse(change.after().path("expires_at").asString());
        long delay = Math.max(0, Duration.between(Instant.now(), expiresAt).toMillis());
        timers.schedule(() -> inventory.release(id), delay, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void close() {
        timers.shutdownNow();
    }

    @Override
    public void restart() {
        timers.shutdownNow();                                   // pending timers die with the process
        timers = Executors.newSingleThreadScheduledExecutor();
    }
}
