package com.engineeringwithspringboot.flink.web;

import static com.engineeringwithspringboot.flink.web.Strategies.pick;

import com.engineeringwithspringboot.flink.clicks.ClickProducer;
import com.engineeringwithspringboot.flink.fraud.Account;
import com.engineeringwithspringboot.flink.fraud.FraudJob;
import com.engineeringwithspringboot.flink.fraud.Rule;
import com.engineeringwithspringboot.flink.fraud.Transaction;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.JsonSchema;
import com.engineeringwithspringboot.flink.pipeline.Jobs;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/**
 * Episode 9. Topics: fraud-transactions, fraud-accounts in; each run writes its own alerts topic
 * (returned by POST /fraud/jobs; read it with isolation.level=read_committed).
 */
@RestController
@RequestMapping("/fraud")
class FraudController {

    private static final JsonSchema<Transaction> TRANSACTIONS = new JsonSchema<>(Transaction.class);
    private static final JsonSchema<Account> ACCOUNTS = new JsonSchema<>(Account.class);
    private static final JsonSchema<Rule> RULES = new JsonSchema<>(Rule.class);

    private final Map<String, FraudJob> strategies;
    private final Jobs jobs;
    private final ClickProducer producer;
    private final JobContext ctx;

    FraudController(Map<String, FraudJob> strategies, Jobs jobs, ClickProducer producer) {
        this.strategies = strategies;
        this.jobs = jobs;
        this.producer = producer;
        this.ctx = jobs.context("fraud", "fraud");
    }

    @PostMapping("/jobs")
    Map<String, String> start(@RequestParam String strategy) {
        var job = pick(strategies, strategy);
        producer.createTopic(FraudJob.transactions(ctx), 2);
        producer.createTopic(FraudJob.accounts(ctx), 1);
        producer.createTopic(FraudJob.rules(ctx), 1);
        var run = jobs.context(strategy + "-" + java.util.UUID.randomUUID().toString().substring(0, 8), "fraud");
        producer.createTopic(FraudJob.alerts(run), 1);
        var jobId = jobs.start(run.runId(), env -> job.define(env, run));
        return Map.of("jobId", jobId.toHexString(), "alerts", FraudJob.alerts(run));
    }

    @PostMapping("/transactions")
    Map<String, Integer> transactions(@RequestBody List<Transaction> transactions) {
        producer.awaitAcknowledged(transactions.stream()
                .map(tx -> producer.send(FraudJob.transactions(ctx), tx.accountId(), TRANSACTIONS.serialize(tx))).toList());
        return Map.of("sent", transactions.size());
    }

    /** Episode 9b: change the large-payment threshold of the running rules-* jobs. */
    @PostMapping("/rules")
    Map<String, Integer> rule(@RequestBody Rule rule) {
        // A rule Kafka did not take would leave the job on the old threshold: fail so the caller can retry.
        producer.awaitAcknowledged(List.of(producer.send(FraudJob.rules(ctx), "large-payment", RULES.serialize(rule))));
        return Map.of("sent", 1);
    }

    @PostMapping("/accounts")
    Map<String, Integer> accounts(@RequestBody List<Account> accounts) {
        producer.awaitAcknowledged(accounts.stream()
                .map(a -> producer.send(FraudJob.accounts(ctx), a.accountId(), ACCOUNTS.serialize(a))).toList());
        return Map.of("sent", accounts.size());
    }
}
