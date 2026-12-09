package com.engineeringwithspringboot.flink.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.pipeline.JsonSchema;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 9: two frauds hidden in ordinary payments. Each must raise exactly one alert, carrying the
 * account owner, visible to a read_committed consumer once the checkpoint commits.
 */
public abstract class FraudContractTest extends FlinkTestSupport {

    static final JsonSchema<Transaction> TRANSACTIONS = new JsonSchema<>(Transaction.class);
    static final JsonSchema<Account> ACCOUNTS = new JsonSchema<>(Account.class);
    static final JsonSchema<Alert> ALERTS = new JsonSchema<>(Alert.class);

    @Autowired Map<String, FraudJob> strategies;

    protected abstract String strategy();

    @Test
    void eachFraudRaisesExactlyOneAlert() {
        newRun(strategy());
        producer.createTopic(FraudJob.transactions(ctx), 2);
        producer.createTopic(FraudJob.accounts(ctx), 1);
        producer.createTopic(FraudJob.alerts(ctx), 1);
        job = jobs.start(ctx.runId(), env -> strategies.get(strategy()).define(env, ctx));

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
        producer.flush();
        tickTransactions(minutes(90));

        // Every alert before 11:20 has reached the sink once its watermark is past that; then commit.
        await().atMost(Duration.ofSeconds(30)).until(() ->
                rest.min(job, "dedupe alerts", "currentInputWatermark") >= minutes(80).toEpochMilli());
        flink.checkpoint(job);

        // The sink commits its transaction when Flink tells it the checkpoint is complete, just after.
        await().atMost(Duration.ofSeconds(10)).pollDelay(Duration.ofSeconds(1)).untilAsserted(() ->
                assertThat(committedAlerts()).as("alerts a read_committed consumer sees").containsExactlyInAnyOrder(
                        "velocity acct-ada Ada",
                        "small-then-large acct-grace Grace"));
    }

    private List<String> committedAlerts() {
        return readTopic(FraudJob.alerts(ctx), "read_committed").stream().map(ALERTS::deserialize)
                .map(alert -> alert.kind() + " " + alert.accountId() + " " + alert.owner()).toList();
    }

    private void account(String id, String owner) {
        producer.send(FraudJob.accounts(ctx), id, ACCOUNTS.serialize(new Account(id, owner)));
        producer.flush();
    }

    private void pay(String account, String card, double amount, Instant at) {
        var tx = new Transaction(UUID.randomUUID().toString(), account, card, amount, at.toEpochMilli());
        producer.send(FraudJob.transactions(ctx), account, TRANSACTIONS.serialize(tx));
    }

    /** Moves event time on both transaction partitions (the tick's account never exists, so it is never paid). */
    private void tickTransactions(Instant at) {
        for (int p = 0; p < 2; p++) {
            var tick = new Transaction("tick-" + UUID.randomUUID(), TICK, TICK, 0, at.toEpochMilli());
            producer.send(FraudJob.transactions(ctx), p, TICK, TRANSACTIONS.serialize(tick));
        }
        producer.flush();
    }
}
