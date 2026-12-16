package com.engineeringwithspringboot.paymentsystem.reconciliation;

import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * When the settlement file is processed: daily, for yesterday (UTC), once the network has closed the day; and on
 * request, which is how the tests and the demo close a day. With {@code reconciliation.sources=inquiry-only} ❌ it
 * never runs: the only way a transaction gets settled after the fact is an inquiry, and only {@code unknown}
 * transactions get one.
 */
@RestController
class SettlementJob {

    private final Settlement settlement;
    private final ReconciliationProperties properties;
    private final InstantSource clock;

    SettlementJob(Settlement settlement, ReconciliationProperties properties, InstantSource clock) {
        this.settlement = settlement;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(cron = "0 15 0 * * *", zone = "UTC")
    void daily() {
        if (properties.settlement().enabled() && enabled()) {
            settlement.run(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(1));
        }
    }

    @PostMapping("/internal/settlement/{date}")
    ResponseEntity<?> run(@PathVariable LocalDate date) {
        if (!enabled()) {
            return ResponseEntity.ok(Map.of("skipped", "reconciliation.sources is inquiry-only"));
        }
        return ResponseEntity.ok(settlement.run(date));
    }

    private boolean enabled() {
        return properties.sources() == ReconciliationProperties.Sources.SETTLEMENT_FILE;
    }
}
