package com.engineeringwithspringboot.showcase.instagram.feed.stores;

import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * The clients of DynamoDB and SQS. None connects before it is used, so the service starts without either; every call has an end, its
 * retries included; and {@link StoreWatch} says in the log when one of the two goes and when it is back.
 */
@Configuration(proxyBeanMethods = false)
public class Stores {

    private static final Duration ONE_TRY = Duration.ofSeconds(1);
    private static final Duration A_CALL = Duration.ofSeconds(3);
    private static final Duration ONE_SEND = Duration.ofSeconds(2);          // SQS
    private static final Duration A_SEND = Duration.ofSeconds(5);
    private static final Duration MOST_A_POLL_MAY_TAKE = Duration.ofSeconds(25);          // SQS waits 20 s at most

    private final StoresProperties stores;
    private final StoreWatch dynamoDbWatch = new StoreWatch("DynamoDB");

    Stores(StoresProperties stores) {
        this.stores = stores;
    }

    @Bean
    DynamoDbClient dynamoDb() {
        return DynamoDbClient.builder().endpointOverride(stores.dynamodb()).region(Region.of(stores.region()))
                .credentialsProvider(credentials())
                .httpClientBuilder(http(256, ONE_TRY))
                .overrideConfiguration(o -> o.apiCallAttemptTimeout(ONE_TRY).apiCallTimeout(A_CALL).addExecutionInterceptor(dynamoDbWatch))
                .build();
    }

    /** Sends are as bounded as everything else. A long poll says for itself how long it takes ({@link #longPoll}). */
    @Bean
    SqsClient sqs() {
        return SqsClient.builder().endpointOverride(stores.sqs()).region(Region.of(stores.region()))
                .credentialsProvider(credentials())
                .httpClientBuilder(http(64, MOST_A_POLL_MAY_TAKE))
                .overrideConfiguration(o -> o.apiCallAttemptTimeout(ONE_SEND).apiCallTimeout(A_SEND).addExecutionInterceptor(new StoreWatch("SQS")))
                .build();
    }

    /** For a receive that waits: the wait, and a send's time on top. */
    public static AwsRequestOverrideConfiguration longPoll(Duration wait) {
        return AwsRequestOverrideConfiguration.builder().apiCallAttemptTimeout(wait.plus(A_SEND)).apiCallTimeout(wait.plus(A_SEND)).build();
    }

    private static Apache5HttpClient.Builder http(int connections, Duration silence) {
        return Apache5HttpClient.builder().maxConnections(connections).connectionTimeout(ONE_TRY).socketTimeout(silence)
                .connectionAcquisitionTimeout(ONE_TRY);
    }

    private StaticCredentialsProvider credentials() {
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(stores.accessKey(), stores.secretKey()));
    }
}
