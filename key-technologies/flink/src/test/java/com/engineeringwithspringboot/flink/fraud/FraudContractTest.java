package com.engineeringwithspringboot.flink.fraud;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 9: two frauds hidden in ordinary payments. Each must raise exactly one alert, carrying the
 * account owner, visible to a read_committed consumer once the checkpoint commits.
 */
public abstract class FraudContractTest extends FraudTestSupport {

    @Test
    void eachFraudRaisesExactlyOneAlert() {
        startFraudJob();

        account("acct-ada", "Ada");
        account("acct-grace", "Grace");
        await().atMost(Duration.ofSeconds(30)).until(() -> rest.sum(job, "enrich", "numRecordsIn") == 2);

        // In event-time order (the two accounts may share a partition):
        // Ada's card: three large payments in 5 minutes, across the 10:30 boundary (velocity).
        // Grace's card: an ordinary payment, then a $5 test charge right before a $2000 one (pattern).
        pay("acct-grace", "card-grace", 49.5, minutes(10));
        pay("acct-ada", "card-ada", 1500, minutes(28));
        pay("acct-ada", "card-ada", 1800, minutes(31));
        pay("acct-ada", "card-ada", 1200, minutes(33));
        pay("acct-grace", "card-grace", 5, minutes(40));
        pay("acct-grace", "card-grace", 2000, minutes(42));
        tickTransactions(minutes(90));

        awaitCommittedAlerts(minutes(80), "velocity acct-ada Ada", "small-then-large acct-grace Grace");
    }
}
