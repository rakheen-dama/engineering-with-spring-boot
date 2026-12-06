package com.engineeringwithspringboot.multistep.cdc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 11: restart the relay three times while orders keep arriving. Each time,
 * Debezium carries on from the last position it saved. Anything published but not yet
 * saved goes out again, and the workers' inbox absorbs the repeats. Nothing is lost.
 * (Tests run a 1 s heartbeat, so heartbeats pass through the outbox router throughout.)
 */
class CdcRelayRestartTest extends OrderContractSupport {

    @Autowired
    CdcRelay relay;

    @Override
    protected String strategy() {
        return "choreography-cdc";
    }

    @Test
    void ordersArrivingWhileTheRelayRestartsAreAllFulfilledOnce() throws InterruptedException {
        var sku = newSku(100);
        List<Long> ids = new CopyOnWriteArrayList<>();

        var customers = Thread.ofVirtual().start(() -> {
            for (int i = 0; i < 30; i++) {
                long id = create(sku, 1);
                startAndSurviveCrash(id);
                ids.add(id);
                pause(Duration.ofMillis(150));        // a steady trickle across the restarts
            }
        });
        for (int restart = 0; restart < 3; restart++) {
            pause(Duration.ofMillis(500));
            relay.stop();
            relay.start();
        }
        customers.join();

        assertThat(ids).hasSize(30);
        await().atMost(SETTLE).pollInterval(Duration.ofMillis(250)).untilAsserted(() ->
                assertThat(ids).allSatisfy(id ->
                        assertThat(audit.facts(id).status()).as("order %d", id).isEqualTo(OrderStatus.COMPLETED)));
        assertThat(ids).allSatisfy(id -> {
            var facts = audit.facts(id);
            assertThat(facts.charges()).as("order %d charges", id).isEqualTo(1);
            assertThat(facts.confirmations()).as("order %d emails", id).isEqualTo(1);
        });
        assertThat(audit.stock(sku)).isEqualTo(70);
        assertThat(relay.isRunning()).as("relay still streaming").isTrue();
    }

    private static void pause(Duration duration) {
        try {
            Thread.sleep(duration);                   // test pacing only
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
