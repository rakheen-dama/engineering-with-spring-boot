package com.engineeringwithspringboot.showcase.instagram.follow.stores;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where DynamoDB and SQS are.
 *
 * @param accessKey in DynamoDB Local each access key has its own tables: this is what keeps this service's its own
 */
@ConfigurationProperties("stores")
record StoresProperties(URI dynamodb, URI sqs, String region, String accessKey, String secretKey) {

    @Override
    public String toString() {
        return "Stores[" + dynamodb + ", " + sqs + " as " + accessKey + "]";
    }
}
