package com.engineeringwithspringboot.dynamodb;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where DynamoDB is. Spring Boot has no service connection for it, so tests fill these from the container. */
@ConfigurationProperties("ewsb.dynamodb")
public record DynamoDbProperties(URI endpoint, String region, String accessKey, String secretKey) {
}
