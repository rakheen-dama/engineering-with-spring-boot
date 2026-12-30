package com.engineeringwithspringboot.jobscheduler.worker.run;

import com.engineeringwithspringboot.jobscheduler.worker.Schema;
import com.engineeringwithspringboot.jobscheduler.worker.WorkerProperties;
import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage.Overlap;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;

/**
 * Episode 3c: one run at a time, for the jobs that ask for it. The lock belongs to the run's message, not to a worker: SQS
 * delivers the same message, with the same id, for every attempt, so whichever worker has the next one has the lock. It is
 * a lease, kept up by the message's heartbeat; if every attempt ends with a dead worker it runs out, and the job goes on.
 */
@Component
class JobLocks {

    enum Answer {
        /** Also if it was before: this is the next attempt. */
        MINE,
        /** The run was handed over twice, and the other message has the lock. */
        THIS_RUN_IS_GOING,
        ANOTHER_RUN_IS_GOING
    }

    private static final Logger log = LoggerFactory.getLogger(JobLocks.class);

    /** By this attempt: a worker that was too slow may find that the next one has the message, and the lock, by now. */
    private static final String HELD = "message_id = :me AND attempt = :attempt";

    private final DynamoDbClient dynamoDb;
    private final InstantSource clock;
    private final Duration grace;

    JobLocks(DynamoDbClient dynamoDb, InstantSource clock, WorkerProperties properties) {
        this.dynamoDb = dynamoDb;
        this.clock = clock;
        this.grace = properties.lockGrace();
    }

    Answer take(Received received, Duration time) {
        if (received.run().overlap() != Overlap.SKIP) {
            return Answer.MINE;
        }
        try {
            dynamoDb.putItem(b -> b.tableName(Schema.LOCKS)
                    .item(Map.of("job_id", s(received.run().jobId()), "run_id", s(received.run().runId()),
                            "message_id", me(received), "attempt", attempt(received),
                            "lease_until", in(time.plus(grace))))
                    .conditionExpression("attribute_not_exists(job_id) OR message_id = :me OR lease_until <= :now")
                    .expressionAttributeValues(Map.of(":me", me(received), ":now", in(Duration.ZERO)))
                    .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD));
            return Answer.MINE;
        } catch (ConditionalCheckFailedException taken) {
            return s(received.run().runId()).equals(taken.item().get("run_id")) ? Answer.THIS_RUN_IS_GOING
                    : Answer.ANOTHER_RUN_IS_GOING;
        }
    }

    /**
     * From now on, for so long: a heartbeat, or the pause before the next attempt. And some grace, because a message that
     * is visible again may have to wait for a free slot, where nobody can renew anything.
     */
    void extend(Received received, Duration time) {
        onlyIfMine(received, () -> dynamoDb.updateItem(b -> b.tableName(Schema.LOCKS).key(key(received))
                .updateExpression("SET lease_until = :until").conditionExpression(HELD)
                .expressionAttributeValues(Map.of(":me", me(received), ":attempt", attempt(received),
                        ":until", in(time.plus(grace))))));
    }

    void release(Received received) {
        onlyIfMine(received, () -> dynamoDb.deleteItem(b -> b.tableName(Schema.LOCKS).key(key(received))
                .conditionExpression(HELD)
                .expressionAttributeValues(Map.of(":me", me(received), ":attempt", attempt(received)))));
    }

    /** If it doesn't work, the lease runs out by itself: the run it belongs to is not worse off. */
    private static void onlyIfMine(Received received, Runnable conditionalWrite) {
        if (received.run().overlap() != Overlap.SKIP) {
            return;
        }
        try {
            conditionalWrite.run();
        } catch (ConditionalCheckFailedException notMine) {
            log.debug("run {} doesn't have its job's lock", received.run().runId());
        } catch (RuntimeException e) {
            log.warn("run {}: its job's lock was left as it is: {}", received.run().runId(), e.toString());
        }
    }

    private static Map<String, AttributeValue> key(Received received) {
        return Map.of("job_id", s(received.run().jobId()));
    }

    private static AttributeValue me(Received received) {
        return s(received.message().messageId());
    }

    private static AttributeValue attempt(Received received) {
        return AttributeValue.fromN(Integer.toString(received.attempt()));
    }

    private static AttributeValue s(String value) {
        return AttributeValue.fromS(value);
    }

    private AttributeValue in(Duration time) {
        return AttributeValue.fromN(Long.toString(clock.instant().plus(time).toEpochMilli()));
    }
}
