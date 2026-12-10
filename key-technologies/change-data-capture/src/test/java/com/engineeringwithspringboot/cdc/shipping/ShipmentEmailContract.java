package com.engineeringwithspringboot.cdc.shipping;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.cdc.CdcIntegrationTest;
import com.engineeringwithspringboot.cdc.Faults;
import com.engineeringwithspringboot.cdc.Pipeline;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 6. A customer gets exactly one shipping email per order the application ships, and none for
 * anything else. Each test waits until the strategy's consumer group has caught up with everything Debezium
 * published (Kafka's committed offset = end offset), then counts the emails in the queue.
 */
@CdcIntegrationTest
public abstract class ShipmentEmailContract {

    @Autowired Map<String, ShipmentEmails> strategies;
    @Autowired Orders orders;
    @Autowired EmailQueue emails;
    @Autowired Pipeline pipeline;
    @Autowired Faults faults;

    protected abstract String strategy();

    ShipmentEmails consumer() {
        return strategies.get(strategy());
    }

    @AfterEach
    void disarm() {
        faults.reset();
    }

    @Test
    void oneEmailPerShippedOrder() {
        long order = orders.place("ada@example.com");
        long wal = pipeline.walPosition();
        orders.ship(order);

        pipeline.awaitApplied(wal, consumer().name(), consumer().topic());
        assertThat(emails.sent(consumer().name(), order)).as("shipping emails for order %d", order).isEqualTo(1);
    }

    @Test
    void aRedeliveredChangeSendsNoSecondEmail() {
        long order = orders.place("grace@example.com");
        faults.crashAfterHandling(consumer().name(), order);   // dies after queueing, before the offset commit
        long wal = pipeline.walPosition();
        orders.ship(order);

        pipeline.awaitApplied(wal, consumer().name(), consumer().topic());
        assertThat(emails.sent(consumer().name(), order))
                .as("shipping emails for order %d after the same change was delivered twice", order).isEqualTo(1);
    }

    @Test
    void aDataRepairSendsNoEmail() {
        long legacy = orders.importLegacyShipped("alan@example.com");   // shipped (and emailed) by the old system
        long wal = pipeline.walPosition();
        orders.normaliseLegacyStatuses();                               // 'shipped' -> 'SHIPPED': a data fix

        pipeline.awaitApplied(wal, consumer().name(), consumer().topic());
        assertThat(emails.sent(consumer().name(), legacy))
                .as("shipping emails for legacy order %d after a status clean-up", legacy).isZero();
    }
}
