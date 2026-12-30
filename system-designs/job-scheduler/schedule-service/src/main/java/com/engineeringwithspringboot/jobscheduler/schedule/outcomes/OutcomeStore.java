package com.engineeringwithspringboot.jobscheduler.schedule.outcomes;

import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.n;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.s;

import com.engineeringwithspringboot.jobscheduler.schedule.Schema;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Outcomes;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunKeys;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStatus;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

/** Writes outcomes to the runs (episode 11). A standard queue may deliver them in another order, and more than once. */
@Component
class OutcomeStore {

    private static final int DONE_IS_FINAL = 1_000_000;

    private final DynamoDbClient dynamoDb;
    private final RunKeys keys;
    private final Outcomes option;

    OutcomeStore(DynamoDbClient dynamoDb, RunKeys keys, ScheduleProperties properties) {
        this.dynamoDb = dynamoDb;
        this.keys = keys;
        this.option = properties.outcomes();
    }

    /** False if the run already knew better. */
    boolean apply(Outcome outcome) {
        var at = outcome.runId().lastIndexOf('@');
        var key = keys.key(outcome.runId().substring(0, at),
                Instant.ofEpochMilli(Long.parseLong(outcome.runId().substring(at + 1))));
        var values = new HashMap<String, AttributeValue>(Map.of(":status", s(outcome.status().name()),
                ":attempt", n(outcome.attempt()), ":news", n(newness(outcome))));
        if (outcome.error() != null) {
            values.put(":error", s(outcome.error()));
        }
        // ❌ last-arrival: whatever comes in last is true.
        var condition = option == Outcomes.LAST_ARRIVAL ? "attribute_exists(due_hour)"
                : "attribute_exists(due_hour) AND (attribute_not_exists(news) OR news < :news)";
        try {
            dynamoDb.updateItem(b -> b.tableName(Schema.RUNS).key(key)
                    .updateExpression("SET #status = :status, attempt = :attempt, news = :news"
                            + (outcome.error() == null ? "" : ", #error = :error"))
                    .conditionExpression(condition)
                    .expressionAttributeNames(outcome.error() == null ? Map.of("#status", "status")
                            : Map.of("#status", "status", "#error", "error"))
                    .expressionAttributeValues(values));
            return true;
        } catch (ConditionalCheckFailedException olderNews) {
            return false;
        }
    }

    /** Later attempts are newer; within one, it goes from running to an end. And what is done stays done. */
    private static int newness(Outcome outcome) {
        return outcome.status() == RunStatus.DONE ? DONE_IS_FINAL : outcome.attempt() * 10 + switch (outcome.status()) {
            case RUNNING -> 1;
            case RETRYING -> 2;
            case FAILED, SKIPPED -> 3;
            default -> throw new IllegalArgumentException("not an outcome: " + outcome.status());
        };
    }
}
