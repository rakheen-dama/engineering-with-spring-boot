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
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 9 and 9b's plumbing: the fraud topics, accounts, payments, rules and the committed alerts. */
abstract class FraudTestSupport extends FlinkTestSupport {

    static final JsonSchema<Transaction> TRANSACTIONS = new JsonSchema<>(Transaction.class);
    static final JsonSchema<Account> ACCOUNTS = new JsonSchema<>(Account.class);
    static final JsonSchema<Rule> RULES = new JsonSchema<>(Rule.class);
    static final JsonSchema<Alert> ALERTS = new JsonSchema<>(Alert.class);

    @Autowired Map<String, FraudJob> strategies;

    protected abstract String strategy();

    /** Fresh fraud topics (transactions on 2 partitions) and the strategy's job, running. */
    void startFraudJob() {
        newRun(strategy());
        producer.createTopic(FraudJob.transactions(ctx), 2);
        producer.createTopic(FraudJob.accounts(ctx), 1);
        producer.createTopic(FraudJob.rules(ctx), 1);
        producer.createTopic(FraudJob.alerts(ctx), 1);
        job = jobs.start(ctx.runId(), env -> strategies.get(strategy()).define(env, ctx));
    }

    void account(String id, String owner) {
        producer.send(FraudJob.accounts(ctx), id, ACCOUNTS.serialize(new Account(id, owner)));
        producer.flush();
    }

    void rule(double largePayment) {
        producer.send(FraudJob.rules(ctx), "large-payment", RULES.serialize(new Rule(largePayment)));
        producer.flush();
    }

    void pay(String account, String card, double amount, Instant at) {
        var tx = new Transaction(UUID.randomUUID().toString(), account, card, amount, at.toEpochMilli());
        producer.send(FraudJob.transactions(ctx), account, TRANSACTIONS.serialize(tx));
    }

    /** Moves event time on both transaction partitions (the tick's account never exists). */
    void tickTransactions(Instant at) {
        producer.flush();
        for (int p = 0; p < 2; p++) {
            var tick = new Transaction("tick-" + UUID.randomUUID(), TICK, TICK, 0, at.toEpochMilli());
            producer.send(FraudJob.transactions(ctx), p, TICK, TRANSACTIONS.serialize(tick));
        }
        producer.flush();
    }

    /**
     * Every alert before {@code before} has reached the sink once the dedup step's watermark is past
     * it; then a checkpoint commits the sink's transaction, and a read_committed reader sees them.
     */
    void awaitCommittedAlerts(Instant before, String... expected) {
        awaitCommittedAlertsNoting(before, "", expected);
    }

    /** As above, with {@code note} added to the failure message. */
    void awaitCommittedAlertsNoting(Instant before, String note, String... expected) {
        await().atMost(Duration.ofSeconds(30)).until(() ->
                rest.min(job, "dedupe alerts", "currentInputWatermark") >= before.toEpochMilli());
        flink.checkpoint(job);
        // The sink commits its transaction when Flink tells it the checkpoint is complete, just after.
        await().atMost(Duration.ofSeconds(10)).pollDelay(Duration.ofSeconds(1)).untilAsserted(() ->
                assertThat(committedAlerts()).as("alerts a read_committed consumer sees%s", note)
                        .containsExactlyInAnyOrder(expected));
    }

    private List<String> committedAlerts() {
        return readTopic(FraudJob.alerts(ctx), "read_committed").stream().map(ALERTS::deserialize)
                .map(alert -> alert.kind() + " " + alert.accountId() + " " + alert.owner()).toList();
    }
}
