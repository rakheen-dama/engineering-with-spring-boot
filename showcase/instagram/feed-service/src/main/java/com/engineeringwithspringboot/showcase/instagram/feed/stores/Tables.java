package com.engineeringwithspringboot.showcase.instagram.feed.stores;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException;
import software.amazon.awssdk.services.dynamodb.model.TableStatus;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveStatus;

/**
 * Creates every table declared as a {@link CreateTableRequest} bean, in the background, every 2 s until they are there: a start never waits
 * for DynamoDB. Also readiness' {@code dynamodb} part: it answers, and the tables are there.
 */
@Component("dynamodbHealthIndicator")
public class Tables implements HealthIndicator {

    /** A table whose rows go by themselves some time after {@code attribute} says so. */
    public record Expiring(String table, String attribute) {
    }

    private static final Logger log = LoggerFactory.getLogger(Tables.class);

    private final DynamoDbClient dynamoDb;
    private final List<CreateTableRequest> tables;
    private final List<Expiring> expiring;
    private volatile boolean there;
    private boolean allExpire;                                          // only create() looks at these two
    private final Set<String> refused = new HashSet<>();

    Tables(DynamoDbClient dynamoDb, List<CreateTableRequest> tables, List<Expiring> expiring) {
        this.dynamoDb = dynamoDb;
        this.tables = tables;
        this.expiring = expiring;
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
        if (there && allExpire) {
            return;
        }
        try {
            if (!there) {
                allExpire = false;
                there = createAll();
            }
            if (there) {
                allExpire = letExpire();
            }
        } catch (SdkException e) {
            if (!StoreWatch.away(e)) {                                  // StoreWatch has said the other
                log.error("the tables can't be created", e);
            }
        }
    }

    /** Whether all can be used now. */
    private boolean createAll() {
        var existing = dynamoDb.listTablesPaginator(b -> { }).tableNames().stream().toList();
        for (var table : tables) {
            if (!existing.contains(table.tableName())) {
                create(table);
            }
        }
        return tables.stream().allMatch(this::active);
    }

    private void create(CreateTableRequest table) {
        try {
            dynamoDb.createTable(table);
            log.info("table {} created", table.tableName());
        } catch (ResourceInUseException e) {
            // another instance was first
        }
    }

    /** Whether all do that should. If not, the next look is soon: nobody waits for it, and without it they would stay for ever. */
    private boolean letExpire() {
        boolean all = true;
        for (var rows : expiring) {
            all &= letExpire(rows);
        }
        return all;
    }

    /** DynamoDB may refuse for an hour after the last change, and says no to the second of two instances that ask at once. */
    private boolean letExpire(Expiring rows) {
        try {
            var now = dynamoDb.describeTimeToLive(b -> b.tableName(rows.table())).timeToLiveDescription().timeToLiveStatus();
            if (now == TimeToLiveStatus.DISABLED) {
                dynamoDb.updateTimeToLive(b -> b.tableName(rows.table()).timeToLiveSpecification(t -> t.enabled(true).attributeName(rows.attribute())));
            }
            return now == TimeToLiveStatus.ENABLED || now == TimeToLiveStatus.ENABLING;
        } catch (DynamoDbException e) {
            if (StoreWatch.away(e)) {
                throw e;
            }
            if (refused.add(rows.table())) {
                log.info("rows of {} can't be set to expire now ({}); trying on quietly", rows.table(), e.getClass().getSimpleName());
            }
            return false;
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
