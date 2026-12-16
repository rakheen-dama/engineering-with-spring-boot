package com.engineeringwithspringboot.paymentsystem.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 6: every committed change to a payment is in its history, in order, whoever made it. A card is declined,
 * then an operator cancels the intent with an UPDATE in psql (a support fix, a data repair, a migration), which no
 * application code runs. {@code payments.audit}: {@code audit-table} ❌ | {@code cdc}.
 */
abstract class AuditContract extends SystemTest {

    protected abstract String option();

    /** The history of one intent as {@code entity:status} entries, oldest first, as this option keeps it. */
    protected abstract List<String> history(String intentId);

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PAYMENTS, "payments.audit", option());
    }

    @Test
    void everyCommittedChangeIsInTheHistoryInOrder() throws Exception {
        var id = newIntent(3100);
        var tx = api.charge(id, Cards.DECLINED).ok();
        assertThat(tx.path("status").asString()).isEqualTo("failed");
        try (var psql = system.connect(Service.PAYMENTS); var update = psql.prepareStatement(
                "UPDATE payment_intents SET status = 'canceled', updated_at = now() WHERE id = ?")) {
            update.setString(1, id);
            assertThat(update.executeUpdate()).isEqualTo(1);
        }

        var expected = List.of("payment_intent:requires_payment_method", "payment_intent:processing",
                "transaction:pending", "transaction:failed", "payment_intent:requires_payment_method",
                "payment_intent:canceled");
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(200)).untilAsserted(() ->
                assertThat(history(id)).as("the history of %s", id).containsExactlyElementsOf(expected));
    }
}
