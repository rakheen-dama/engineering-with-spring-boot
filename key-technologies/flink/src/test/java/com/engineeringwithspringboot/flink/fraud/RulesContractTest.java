package com.engineeringwithspringboot.flink.fraud;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.stream.IntStream;
import org.awaitility.core.ConditionTimeoutException;
import org.apache.flink.runtime.state.KeyGroupRangeAssignment;
import org.junit.jupiter.api.Test;

/**
 * Episode 9b: while the job runs, the fraud team lowers "large payment" from $1000 to $500. Two
 * accounts, each handled by a different parallel subtask, then make three $700 payments in a few
 * minutes. Under the new rule both are velocity fraud; each must raise its alert.
 */
public abstract class RulesContractTest extends FraudTestSupport {

    @Test
    void aRuleChangeReachesEverySubtask() {
        startFraudJob();

        var onSubtask0 = accountOnSubtask(0);
        var onSubtask1 = accountOnSubtask(1);
        account(onSubtask0, "Ada");
        account(onSubtask1, "Grace");
        await().atMost(Duration.ofSeconds(30)).until(() -> rest.sum(job, "enrich", "numRecordsIn") == 2);

        rule(500);
        // Give the rule up to 10 s to reach every "large payments" subtask (Flink's per-subtask
        // numRecordsIn: only the rule has gone through it so far). If it never does, carry on: the
        // payments will show what that means.
        try {
            await().atMost(Duration.ofSeconds(10)).until(() ->
                    rest.perSubtask(job, "large payments", "numRecordsIn").stream().allMatch(n -> n >= 1));
        } catch (ConditionTimeoutException notEverySubtask) {
            // the rule reached only some subtasks
        }
        var ruleDelivery = rest.perSubtask(job, "large payments", "numRecordsIn");

        for (int m : new int[] {10, 12, 14}) {
            pay(onSubtask0, "card-ada", 700, minutes(m));
            pay(onSubtask1, "card-grace", 700, minutes(m));
        }
        tickTransactions(minutes(90));

        awaitCommittedAlertsNoting(minutes(80), " (the rule reached the 'large payments' subtasks: " + ruleDelivery + ")",
                "velocity " + onSubtask0 + " Ada", "velocity " + onSubtask1 + " Grace");
    }

    /**
     * An account id whose key Flink assigns to the given subtask of the 2-way "enrich" operator (128 key
     * groups, the default maximum parallelism). Payments leave "enrich" for the same-numbered subtask.
     */
    private static String accountOnSubtask(int subtask) {
        return IntStream.range(0, 100).mapToObj(i -> "acct-" + i)
                .filter(id -> KeyGroupRangeAssignment.assignKeyToParallelOperator(id, 128, 2) == subtask)
                .findFirst().orElseThrow();
    }
}
