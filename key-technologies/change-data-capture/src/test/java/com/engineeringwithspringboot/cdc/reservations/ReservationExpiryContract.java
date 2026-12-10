package com.engineeringwithspringboot.cdc.reservations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.cdc.CdcIntegrationTest;
import com.engineeringwithspringboot.cdc.Pipeline;
import com.engineeringwithspringboot.cdc.ShopConnector;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8. Every reservation that expires gives its stock back exactly once, even if the process restarts
 * while the reservation is still running. Checked in Postgres: available stock and released reservations.
 */
@CdcIntegrationTest
public abstract class ReservationExpiryContract {

    @Autowired Map<String, ReservationExpiry> strategies;
    @Autowired Inventory inventory;
    @Autowired Pipeline pipeline;

    String sku;

    protected abstract String strategy();

    ReservationExpiry expiry() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void stock() {
        sku = "sku-" + UUID.randomUUID();
        inventory.restock(sku, 10);
    }

    @Test
    void anExpiredHoldGivesItsStockBack() {
        expiry().reserve(sku, 3, Duration.ofSeconds(1));
        assertThat(inventory.available(sku)).isEqualTo(7);

        assertStockReturned(Duration.ofSeconds(10));
    }

    @Test
    void aRestartDoesNotLoseTheExpiry() {
        expiry().reserve(sku, 3, Duration.ofSeconds(6));
        // Everything published has been consumed and committed: Kafka will not deliver the insert again.
        pipeline.awaitApplied(CdcTimer.GROUP, ShopConnector.topic("reservations"));
        assertThat(inventory.available(sku)).as("precondition: the hold is still running when the process restarts")
                .isEqualTo(7);

        expiry().restart();

        assertStockReturned(Duration.ofSeconds(20));
    }

    private void assertStockReturned(Duration within) {
        await().atMost(within).pollInterval(Duration.ofMillis(250)).untilAsserted(() -> {
            expiry().tick();
            assertThat(inventory.available(sku)).as("available %s (10 before, 3 held)", sku).isEqualTo(10);
        });
        assertThat(inventory.releases(sku)).as("reservations of %s released", sku).isEqualTo(1);
    }
}
