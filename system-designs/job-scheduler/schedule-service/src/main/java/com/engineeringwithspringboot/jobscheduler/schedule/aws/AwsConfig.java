package com.engineeringwithspringboot.jobscheduler.schedule.aws;

import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.sqs.SqsClient;

/** The AWS clients, each with timeouts. The SDK tries a failed request again, a bounded number of times. */
@Configuration
class AwsConfig {

    @Bean
    DynamoDbClient dynamoDb(AwsProperties aws, DynamoMeter meter) {
        return DynamoDbClient.builder().endpointOverride(aws.dynamodb()).region(Region.of(aws.region()))
                .credentialsProvider(credentials(aws))
                .httpClientBuilder(http())
                .overrideConfiguration(o -> o.addExecutionInterceptor(meter)
                        .apiCallAttemptTimeout(Duration.ofSeconds(2)).apiCallTimeout(Duration.ofSeconds(8)))
                .build();
    }

    @Bean
    SqsClient sqs(AwsProperties aws, ObjectProvider<SqsInterceptor> interceptors) {
        return SqsClient.builder().endpointOverride(aws.sqs()).region(Region.of(aws.region()))
                .credentialsProvider(credentials(aws))
                .httpClientBuilder(http())
                .overrideConfiguration(o -> {
                    interceptors.forEach(o::addExecutionInterceptor);
                    o.apiCallTimeout(Duration.ofSeconds(30));                              // long polls take up to 20 s
                })
                .build();
    }

    private static Apache5HttpClient.Builder http() {
        return Apache5HttpClient.builder().maxConnections(256).connectionTimeout(Duration.ofSeconds(2))
                .socketTimeout(Duration.ofSeconds(25));
    }

    private static StaticCredentialsProvider credentials(AwsProperties aws) {
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(aws.accessKey(), aws.secretKey()));
    }
}
