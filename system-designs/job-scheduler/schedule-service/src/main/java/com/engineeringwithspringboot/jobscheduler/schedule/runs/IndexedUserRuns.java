package com.engineeringwithspringboot.jobscheduler.schedule.runs;

import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.s;

import com.engineeringwithspringboot.jobscheduler.schedule.Schema;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * A second index on the same runs, by user. DynamoDB keeps it up to date, for a write unit with every change of a run's
 * status, and with a short delay.
 */
@Component
@ConditionalOnProperty(name = "schedule.by-user", havingValue = "index")
class IndexedUserRuns implements UserRuns {

    /** A filter works on what has been read: looking for one FAILED run among thousands ends after this many pages. */
    private static final int MOST_QUERIES = 10;

    private final DynamoDbClient dynamoDb;

    IndexedUserRuns(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public Page page(String userId, RunStatus status, String before, int size) {
        var values = new HashMap<String, AttributeValue>(Map.of(":user", s(userId)));
        var names = new HashMap<String, String>();
        if (status != null) {
            values.put(":status", s(status.name()));
            names.put("#status", "status");
        }
        var runs = new ArrayList<Run>();
        var from = before;
        for (int i = 0; i < MOST_QUERIES && runs.size() < size; i++) {
            var start = from;
            if (start != null) {
                values.put(":before", s(start));
            }
            int wanted = size - runs.size();
            var response = dynamoDb.query(b -> b.tableName(Schema.RUNS).indexName(Schema.BY_USER)
                    .keyConditionExpression("user_id = :user" + (start == null ? "" : " AND due_job < :before"))
                    .filterExpression(status == null ? null : "#status = :status")
                    .expressionAttributeNames(names.isEmpty() ? null : names).expressionAttributeValues(values)
                    .scanIndexForward(false).limit(status == null ? wanted : Math.max(wanted, 100)));
            for (var item : response.items()) {
                if (runs.size() == size) {
                    return new Page(runs, from);                       // more than fit: go on after the last one shown
                }
                runs.add(RunStore.run(item));
                from = item.get("due_job").s();
            }
            if (!response.hasLastEvaluatedKey()) {
                return new Page(runs, null);
            }
            if (runs.size() < size) {
                from = response.lastEvaluatedKey().get("due_job").s();
            }
        }
        return new Page(runs, from);
    }
}
