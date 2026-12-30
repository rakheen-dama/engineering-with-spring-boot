package com.engineeringwithspringboot.jobscheduler.schedule.runs;

import static com.engineeringwithspringboot.jobscheduler.schedule.aws.Items.s;

import com.engineeringwithspringboot.jobscheduler.schedule.Schema;
import java.util.Comparator;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/** ❌ The table is laid out by time, so finding one user's runs means reading everybody's. */
@Component
@ConditionalOnProperty(name = "schedule.by-user", havingValue = "scan")
class ScannedUserRuns implements UserRuns {

    private final DynamoDbClient dynamoDb;

    ScannedUserRuns(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public Page page(String userId, RunStatus status, String before, int size) {
        var runs = dynamoDb.scanPaginator(b -> b.tableName(Schema.RUNS).filterExpression("user_id = :user")
                        .expressionAttributeValues(Map.of(":user", s(userId)))).items().stream()
                .map(RunStore::run)
                .filter(run -> status == null || run.status() == status)
                .filter(run -> before == null || RunKeys.dueJob(run.due(), run.jobId()).compareTo(before) < 0)
                .sorted(Comparator.comparing((Run run) -> RunKeys.dueJob(run.due(), run.jobId())).reversed())
                .limit(size + 1L).toList();
        if (runs.size() <= size) {
            return new Page(runs, null);
        }
        var last = runs.get(size - 1);
        return new Page(runs.subList(0, size), RunKeys.dueJob(last.due(), last.jobId()));
    }
}
