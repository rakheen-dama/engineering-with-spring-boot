package com.engineeringwithspringboot.dynamodb;

import java.time.InstantSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;

/**
 * The low-level SDK v2 clients, pointed at {@code ewsb.dynamodb.endpoint}. The connection pool is raised from
 * the Apache 5 client's default of 50 because the concurrency contracts start a few hundred virtual threads.
 */
@Configuration(proxyBeanMethods = false)
class DynamoDbConfig {

    @Bean(destroyMethod = "close")
    DynamoDbClient dynamoDb(DynamoDbProperties props) {
        return DynamoDbClient.builder()
                .endpointOverride(props.endpoint())
                .region(Region.of(props.region()))
                .credentialsProvider(credentials(props))
                .httpClientBuilder(Apache5HttpClient.builder().maxConnections(256))
                .build();
    }

    /** Episode 8: reads a table's change stream. */
    @Bean(destroyMethod = "close")
    DynamoDbStreamsClient dynamoDbStreams(DynamoDbProperties props) {
        return DynamoDbStreamsClient.builder()
                .endpointOverride(props.endpoint())
                .region(Region.of(props.region()))
                .credentialsProvider(credentials(props))
                .httpClientBuilder(Apache5HttpClient.builder())
                .build();
    }

    /** Message ids carry the time; tests swap in a clock they can stop. */
    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }

    private static StaticCredentialsProvider credentials(DynamoDbProperties props) {
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(props.accessKey(), props.secretKey()));
    }
}
