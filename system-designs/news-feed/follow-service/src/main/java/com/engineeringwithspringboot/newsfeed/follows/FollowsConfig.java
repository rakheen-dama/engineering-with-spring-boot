package com.engineeringwithspringboot.newsfeed.follows;

import com.engineeringwithspringboot.newsfeed.follows.aws.Outbound;
import com.engineeringwithspringboot.newsfeed.follows.stream.StreamRelay;
import com.engineeringwithspringboot.newsfeed.follows.trace.TraceContexts;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class FollowsConfig {

    /** A new follow, as feed-service gets it ({@code contracts/events/followed.schema.json}). */
    record Followed(String followerId, String followeeId) {
    }

    @Bean
    CelebrityFlag celebrityFlag(FollowsProperties properties, DynamoDbClient dynamoDb) {
        return switch (properties.flag()) {
            case ON_FOLLOW -> new FlagOnFollow(dynamoDb);
            case ON_ACCOUNT -> new FlagOnAccount(dynamoDb, properties.celebrityRefresh());
        };
    }

    /** New follows go out through the table's stream, as posts do in post-service: none is lost to a crash. */
    @Bean
    StreamRelay relay(DynamoDbClient dynamoDb, DynamoDbStreamsClient streams, SqsClient sqs, JsonMapper json,
                      FollowsProperties properties, TraceContexts traces) {
        var queue = new Outbound(sqs, properties.followsQueue());
        return new StreamRelay(dynamoDb, streams, Schema.FOLLOWS, properties.relayInterval(), follow -> {
            var trace = follow.containsKey("traceparent") ? follow.get("traceparent").s() : null;
            traces.continueTrace(trace, "relay follow", () -> queue.send(json.writeValueAsString(
                    new Followed(follow.get("follower_id").s(), follow.get("followee_id").s())), traces.current()));
        });
    }
}
