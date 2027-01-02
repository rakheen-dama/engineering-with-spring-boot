package com.engineeringwithspringboot.showcase.instagram.follow.stores;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException;
import software.amazon.awssdk.services.dynamodb.model.TableStatus;

/**
 * Creates every table declared as a {@link CreateTableRequest} bean, in the background, every 2 s until they are there: a start never waits
 * for DynamoDB. Also readiness' {@code dynamodb} part: it answers, and the tables are there.
 */
@Component("dynamodbHealthIndicator")
public class Tables implements HealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(Tables.class);

    private final DynamoDbClient dynamoDb;
    private final List<CreateTableRequest> tables;
    private volatile boolean there;

    Tables(DynamoDbClient dynamoDb, List<CreateTableRequest> tables) {
        this.dynamoDb = dynamoDb;
        this.tables = tables;
    }

    /** Whether all of them can be used. */
    public boolean there() {
        return there;
    }

    /**
     * Whether this is DynamoDB saying that a table isn't there: not yet, or not any more, and then it is made again. Either way it can't now, and
     * the same call is worth another try.
     */
    public boolean missing(Throwable e) {
        if (!(e instanceof ResourceNotFoundException)) {
            return false;
        }
        if (there) {
            there = false;
            log.warn("a table is gone; making it again");
        }
        return true;
    }

    @Scheduled(fixedDelay = 2_000)
    void create() {
        if (there) {
            return;
        }
        try {
            var existing = dynamoDb.listTablesPaginator(b -> { }).tableNames().stream().toList();
            for (var table : tables) {
                if (!existing.contains(table.tableName())) {
                    create(table);
                }
            }
            there = tables.stream().allMatch(this::active);
        } catch (SdkException e) {
            if (!StoreWatch.away(e)) {                                  // StoreWatch has said the other
                log.error("the tables can't be created", e);
            }
        }
    }

    private void create(CreateTableRequest table) {
        try {
            dynamoDb.createTable(table);
            log.info("table {} created", table.tableName());
        } catch (ResourceInUseException e) {
            // another instance was first
        }
    }

    private boolean active(CreateTableRequest table) {
        return dynamoDb.describeTable(b -> b.tableName(table.tableName())).table().tableStatus() == TableStatus.ACTIVE;
    }

    @Override
    public Health health() {
        if (!there) {
            return Health.down().build();
        }
        try {
            dynamoDb.listTables(b -> b.limit(1));
            return Health.up().build();
        } catch (SdkException e) {
            return Health.down().build();
        }
    }
}
