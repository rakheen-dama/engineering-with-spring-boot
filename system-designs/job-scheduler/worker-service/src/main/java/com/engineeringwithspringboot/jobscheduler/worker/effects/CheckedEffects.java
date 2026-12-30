package com.engineeringwithspringboot.jobscheduler.worker.effects;

import com.engineeringwithspringboot.jobscheduler.worker.Schema;
import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * ❌ Keeps a table of the runs that are done, and looks there first. That stops a second message, but the email and the
 * table are two systems: a worker that dies between them has sent the one and not written the other.
 */
@Component
@ConditionalOnProperty(name = "worker.effects", havingValue = "check-table")
class CheckedEffects implements Effects {

    private final Outside outside;
    private final DynamoDbClient dynamoDb;

    CheckedEffects(Outside outside, DynamoDbClient dynamoDb) {
        this.outside = outside;
        this.dynamoDb = dynamoDb;
    }

    @Override
    public void perform(RunMessage run, int attempt) {
        var key = Map.of("run_id", AttributeValue.fromS(run.runId()));
        if (dynamoDb.getItem(b -> b.tableName(Schema.DONE).key(key).consistentRead(true)).hasItem()) {
            return;
        }
        outside.call(run, attempt, null);
        dynamoDb.putItem(b -> b.tableName(Schema.DONE).item(key));
    }
}
