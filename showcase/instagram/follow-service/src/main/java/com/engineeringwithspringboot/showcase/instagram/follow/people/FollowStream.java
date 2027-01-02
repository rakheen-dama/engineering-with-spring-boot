package com.engineeringwithspringboot.showcase.instagram.follow.people;

import com.engineeringwithspringboot.showcase.instagram.follow.FollowProperties;
import com.engineeringwithspringboot.showcase.instagram.follow.Schema;
import com.engineeringwithspringboot.showcase.instagram.follow.relay.Message;
import com.engineeringwithspringboot.showcase.instagram.follow.relay.StreamRelay;
import com.engineeringwithspringboot.showcase.instagram.follow.stores.Tables;
import java.time.InstantSource;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.OperationType;
import software.amazon.awssdk.services.dynamodb.model.Record;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;

/** Sends every follow, and every end of one, to feed-service's queue {@code feed-follows} (contracts/events.md). */
@Configuration(proxyBeanMethods = false)
class FollowStream {

    /** contracts/schemas/follow-changed.schema.json. */
    private record FollowChanged(String type, String followerId, String authorId) {
    }

    @Bean
    CreateTableRequest streamPositionsTable() {
        return StreamRelay.positions();
    }

    @Bean
    StreamRelay relay(DynamoDbClient dynamoDb, DynamoDbStreamsClient streams, SqsClient sqs, InstantSource clock, Tables tables,
                      FollowProperties properties, JsonMapper json) {
        return new StreamRelay(dynamoDb, streams, sqs, clock, Schema.FOLLOWS, properties.followsQueue(), tables::there,
                change -> message(change, json));
    }

    /** A row that is gone has no image any more, and so no trace: its keys are enough. */
    private static Optional<Message> message(Record change, JsonMapper json) {
        var type = switch (change.eventName()) {
            case OperationType.INSERT -> "followed";
            case OperationType.REMOVE -> "unfollowed";
            default -> null;
        };
        if (type == null) {
            return Optional.empty();
        }
        var keys = change.dynamodb().keys();
        var trace = change.dynamodb().newImage().get("traceparent");
        return Optional.of(new Message(json.writeValueAsString(new FollowChanged(type, keys.get("follower_id").s(), keys.get("followee_id").s())),
                trace == null ? null : trace.s()));
    }
}
