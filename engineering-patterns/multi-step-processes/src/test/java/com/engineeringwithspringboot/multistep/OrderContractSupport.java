package com.engineeringwithspringboot.multistep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.multistep.external.Inventory;
import com.engineeringwithspringboot.multistep.order.Audit;
import com.engineeringwithspringboot.multistep.order.OrderRequest;
import com.engineeringwithspringboot.multistep.order.OrderService;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.support.FailureInjector;
import com.engineeringwithspringboot.multistep.support.SimulatedCrashException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;

/** What every contract needs: place orders, break things, and read back what really happened. */
@MultiStepIntegrationTest
public abstract class OrderContractSupport {

    /** Long enough for a lease to expire and recovery, Kafka redelivery or Temporal retries to finish the job. */
    protected static final Duration SETTLE = Duration.ofSeconds(25);

    @Autowired
    protected OrderService orders;

    @Autowired
    protected Audit audit;

    @Autowired
    protected Inventory inventory;

    @Autowired
    protected FailureInjector failures;

    protected abstract String strategy();

    @AfterEach
    void disarmEverything() {
        failures.reset();
    }

    protected String newSku(int stock) {
        var sku = "sku-" + UUID.randomUUID();
        inventory.addSku(sku, stock);
        return sku;
    }

    protected long create(String sku, int quantity) {
        return create(sku, quantity, 4_999, false);
    }

    protected long create(String sku, int quantity, long amountCents, boolean pickRequired) {
        return orders.create(strategy(), new OrderRequest(sku, quantity, amountCents, pickRequired));
    }

    /** Starts the order. If the injected crash fires on this thread, the "process" died: carry on as the outside world. */
    protected void startAndSurviveCrash(long orderId) {
        try {
            orders.start(orderId);
        } catch (SimulatedCrashException processDied) {
            // Whatever this thread knew is gone. Recovery (if any) has to come from somewhere else.
        }
    }

    /** Waits for the order to reach {@code expected}, failing with everything we know about it if it doesn't. */
    protected Audit.OrderFacts awaitStatus(long orderId, OrderStatus expected) {
        await().atMost(SETTLE).pollInterval(Duration.ofMillis(100)).untilAsserted(() ->
                assertThat(audit.facts(orderId).status())
                        .as("order %d should end %s, but: %s", orderId, expected, audit.facts(orderId))
                        .isEqualTo(expected));
        return audit.facts(orderId);
    }
}
