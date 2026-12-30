package com.engineeringwithspringboot.jobscheduler.schedule.runs;

import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.instant;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.n;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.s;
import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.string;

import com.engineeringwithspringboot.jobscheduler.schedule.Schema;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

/** The runs, by the time they are due. */
@Component
public class RunStore {

    private final DynamoDbClient dynamoDb;
    private final RunKeys keys;

    RunStore(DynamoDbClient dynamoDb, RunKeys keys) {
        this.dynamoDb = dynamoDb;
        this.keys = keys;
    }

    /** False if it is there already. */
    public boolean putIfAbsent(Run run) {
        try {
            dynamoDb.putItem(b -> b.tableName(Schema.RUNS).item(item(run))
                    .conditionExpression("attribute_not_exists(due_hour)"));
            return true;
        } catch (ConditionalCheckFailedException alreadyThere) {
            return false;
        }
    }

    /** A shard's runs due from {@code from} to {@code to} that nobody has handed over, earliest first. */
    public List<Run> pending(int shard, Instant from, Instant to) {
        var pending = new ArrayList<Run>();
        for (var bucket : keys.buckets(shard, from, to)) {
            dynamoDb.queryPaginator(b -> b.tableName(Schema.RUNS).consistentRead(true)
                    .keyConditionExpression("due_hour = :hour AND due_job BETWEEN :from AND :to")
                    .filterExpression("#status = :pending")
                    .expressionAttributeNames(Map.of("#status", "status"))
                    .expressionAttributeValues(Map.of(":hour", s(bucket), ":from", s(RunKeys.dueJob(from, "")),
                            ":to", s(RunKeys.dueJob(to, "~")), ":pending", s(RunStatus.PENDING.name()))))
                    .items().forEach(item -> pending.add(run(item)));
        }
        return pending;
    }

    /** By the user's index, which is a moment behind (episode 3c's ❌ option). */
    public boolean anyRunning(Job job) {
        return dynamoDb.queryPaginator(b -> b.tableName(Schema.RUNS).indexName(Schema.BY_USER)
                        .keyConditionExpression("user_id = :user")
                        .filterExpression("job_id = :job AND #status IN (:running, :retrying)")
                        .expressionAttributeNames(Map.of("#status", "status"))
                        .expressionAttributeValues(Map.of(":user", s(job.userId()), ":job", s(job.jobId()),
                                ":running", s(RunStatus.RUNNING.name()), ":retrying", s(RunStatus.RETRYING.name()))))
                .items().stream().findAny().isPresent();
    }

    /** Is it there, and has nobody handed it over? */
    public boolean isPending(Run run) {
        var item = dynamoDb.getItem(b -> b.tableName(Schema.RUNS).key(keys.key(run.jobId(), run.due()))
                .consistentRead(true)).item();
        return RunStatus.PENDING.name().equals(string(item, "status"));
    }

    /** From PENDING to {@code status}. A run that has got further already is left alone. */
    public void mark(Run run, RunStatus status) {
        try {
            dynamoDb.updateItem(b -> b.tableName(Schema.RUNS).key(keys.key(run.jobId(), run.due()))
                    .updateExpression("SET #status = :status").conditionExpression("#status = :pending")
                    .expressionAttributeNames(Map.of("#status", "status"))
                    .expressionAttributeValues(Map.of(":status", s(status.name()),
                            ":pending", s(RunStatus.PENDING.name()))));
        } catch (ConditionalCheckFailedException furtherAlready) {
            // a worker was faster than this, or another watcher
        }
    }

    public Map<String, AttributeValue> item(Run run) {
        var item = new HashMap<>(keys.key(run.jobId(), run.due()));
        item.put("job_id", s(run.jobId()));
        item.put("due", n(run.due()));
        item.put("user_id", s(run.userId()));
        item.put("task", s(run.task()));
        item.put("status", s(run.status().name()));
        if (run.traceparent() != null) {
            item.put("traceparent", s(run.traceparent()));
        }
        if (run.claimedUntil() != null) {
            item.put("claimed_until", n(run.claimedUntil()));
        }
        return item;
    }

    static Run run(Map<String, AttributeValue> item) {
        var attempt = item.get("attempt");
        return new Run(string(item, "job_id"), instant(item, "due"), string(item, "user_id"), string(item, "task"),
                RunStatus.valueOf(string(item, "status")), attempt == null ? 0 : Integer.parseInt(attempt.n()),
                string(item, "error"), string(item, "traceparent"), instant(item, "claimed_until"));
    }
}
