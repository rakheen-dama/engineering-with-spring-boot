package com.engineeringwithspringboot.multistep.external;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.Race;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.support.Action;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;

/**
 * Episode 5: the order waits on a person. The warehouse's "picked" call can land on
 * any instance, can arrive twice, or never arrive (then the order is cancelled once
 * the deadline passes), or arrive after the cancellation and change nothing.
 */
public abstract class ExternalEventContractTest extends OrderContractSupport {

    @Autowired
    JdbcConnectionDetails db;

    @Autowired
    KafkaConnectionDetails kafka;

    @Autowired
    MultiStepProperties properties;

    @Test
    void aPickOnTheSameInstanceCompletesTheOrder() {
        var sku = newSku(5);
        long id = placeAndAwaitPick(sku);

        orders.picked(id);

        assertThat(awaitStatus(id, OrderStatus.COMPLETED).confirmations()).isEqualTo(1);
    }

    @Test
    void aPickThatLandsOnAnotherInstanceCompletesTheOrder() throws Exception {
        var sku = newSku(5);
        try (var instanceB = new SecondInstance(db, kafka, properties)) {   // boot B before the deadline clock starts
            long id = placeAndAwaitPick(sku);

            instanceB.postPicked(id);

            var facts = awaitStatus(id, OrderStatus.COMPLETED);
            assertThat(facts.confirmations()).as("confirmation emails").isEqualTo(1);
            assertThat(facts.netCents()).as("money kept").isEqualTo(4_999);
        }
    }

    @Test
    void aPickThatArrivesBeforeTheOrderHasParkedIsNotLost() {
        var sku = newSku(5);
        long id = create(sku, 2, 4_999, true);
        failures.crashOnce(id, Action.LABEL, STEP_RECORDED);   // labelled, then died before parking
        startAndSurviveCrash(id);

        orders.picked(id);                                       // the warehouse is quick

        assertThat(awaitStatus(id, OrderStatus.COMPLETED).confirmations()).isEqualTo(1);
    }

    @Test
    void duplicatePicksSendOneConfirmation() throws InterruptedException {
        var sku = newSku(5);
        long id = placeAndAwaitPick(sku);

        Race.run(5, i -> {
            orders.picked(id);
            return null;
        });

        assertThat(awaitStatus(id, OrderStatus.COMPLETED).confirmations()).isEqualTo(1);
    }

    @Test
    void nobodyPicksBeforeTheDeadlineSoTheOrderIsCancelledAndRefunded() {
        var sku = newSku(5);
        long id = placeAndAwaitPick(sku);

        var facts = awaitStatus(id, OrderStatus.COMPENSATED);

        assertThat(facts.netCents()).as("money kept").isZero();
        assertThat(facts.activeReservations()).as("stock still held").isZero();
        assertThat(facts.activeLabels()).as("labels still live").isZero();
        assertThat(facts.confirmations()).as("confirmation emails").isZero();
        assertThat(audit.stock(sku)).isEqualTo(5);
    }

    @Test
    void aPickAfterTheDeadlineChangesNothing() {
        var sku = newSku(5);
        long id = placeAndAwaitPick(sku);
        awaitStatus(id, OrderStatus.COMPENSATED);

        orders.picked(id);

        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            var facts = audit.facts(id);
            assertThat(facts.status()).isEqualTo(OrderStatus.COMPENSATED);
            assertThat(facts.confirmations()).isZero();
        });
    }

    private long placeAndAwaitPick(String sku) {
        long id = create(sku, 2, 4_999, true);
        startAndSurviveCrash(id);
        awaitStatus(id, OrderStatus.AWAITING_PICK);
        return id;
    }
}
