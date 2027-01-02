package com.engineeringwithspringboot.showcase.instagram.feed.stores;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.feed.support.Seen;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Stores;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.DescribeTimeToLiveResponse;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveStatus;

/** Rows that should go by themselves do so in the end, whatever DynamoDB says at first; and nobody waits for that. */
@ExtendWith(OutputCaptureExtension.class)
class RowsExpireTest {

    private static final CreateTableRequest THINGS = CreateTableRequest.builder().tableName("things").billingMode(BillingMode.PAY_PER_REQUEST)
            .attributeDefinitions(a -> a.attributeName("id").attributeType(ScalarAttributeType.S))
            .keySchema(k -> k.attributeName("id").keyType(KeyType.HASH)).build();

    private final AtomicInteger looks = new AtomicInteger();
    private final AtomicInteger tries = new AtomicInteger();

    /** It is being switched off at the first look, and DynamoDB refuses twice: "modified multiple times within a fixed interval". */
    @Test
    void itLooksAgainUntilTheyDo(CapturedOutput output) {
        try (var real = DynamoDbClient.builder().endpointOverride(URI.create(Stores.dynamoDb())).region(Region.EU_WEST_1).credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create("expire" + UUID.randomUUID().toString().substring(0, 8), "local"))).build()) {
            var tables = new Tables(Seen.client(DynamoDbClient.class, real, (method, arguments, call) -> {
                if (method.equals("describeTimeToLive") && looks.incrementAndGet() == 1) {
                    return DescribeTimeToLiveResponse.builder().timeToLiveDescription(d -> d.timeToLiveStatus(TimeToLiveStatus.DISABLING)).build();
                }
                if (method.equals("updateTimeToLive") && tries.incrementAndGet() <= 2) {
                    throw DynamoDbException.builder().statusCode(400).message("not now (test)").build();
                }
                return call.go();
            }), List.of(THINGS), List.of(new Tables.Expiring("things", "expires_at")));

            for (int i = 0; i < 20 && !tables.there(); i++) {
                tables.create();
            }
            assertThat(tables.there()).as("they can be used").isTrue();
            assertThat(tries).as("it is still being switched off").hasValue(0);
            for (int i = 0; i < 10; i++) {
                tables.create();
            }
            var ttl = real.describeTimeToLive(b -> b.tableName("things")).timeToLiveDescription();
            assertThat(ttl.timeToLiveStatus()).isIn(TimeToLiveStatus.ENABLING, TimeToLiveStatus.ENABLED);
            assertThat(ttl.attributeName()).isEqualTo("expires_at");
            assertThat(tries).hasValue(3);
            assertThat(looks).as("once it is on, nobody looks any more").hasValueLessThan(7);
            assertThat(output.getAll().lines().filter(line -> line.contains("rows of things"))).as("one line, not one for each try").hasSize(1);
        }
    }
}
