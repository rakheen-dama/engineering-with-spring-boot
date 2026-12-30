package com.engineeringwithspringboot.jobscheduler.schedule.aws;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where DynamoDB and SQS are. DynamoDB Local gives every access key its own tables (compose.yaml leaves out
 * {@code -sharedDb}), so this service's key is what keeps its tables its own.
 */
@ConfigurationProperties("aws")
public record AwsProperties(URI dynamodb, URI sqs, String region, String accessKey, String secretKey) {
}
