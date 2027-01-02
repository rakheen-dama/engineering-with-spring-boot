package com.engineeringwithspringboot.showcase.instagram.post.posts;

import com.engineeringwithspringboot.showcase.instagram.post.PostProperties;
import com.engineeringwithspringboot.showcase.instagram.post.relay.Message;
import com.engineeringwithspringboot.showcase.instagram.post.relay.StreamRelay;
import com.engineeringwithspringboot.showcase.instagram.post.stores.Schema;
import com.engineeringwithspringboot.showcase.instagram.post.stores.Tables;
import java.time.InstantSource;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.OperationType;
import software.amazon.awssdk.services.dynamodb.model.Record;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;

/** Sends every new post to feed-service's queue {@code feed-fanout} (contracts/events.md). */
@Configuration(proxyBeanMethods = false)
class PostStream {

    /** contracts/schemas/post-created.schema.json. */
    private record PostCreated(String postId, String authorId) {
    }

    @Bean
    StreamRelay relay(DynamoDbClient dynamoDb, DynamoDbStreamsClient streams, SqsClient sqs, InstantSource clock, Tables tables,
                      PostProperties properties, JsonMapper json) {
        return new StreamRelay(dynamoDb, streams, sqs, clock, Schema.POSTS, properties.fanoutQueue(), tables::there, change -> message(change, json));
    }

    private static Optional<Message> message(Record change, JsonMapper json) {
        if (change.eventName() != OperationType.INSERT) {
            return Optional.empty();
        }
        var post = change.dynamodb().newImage();
        var trace = post.get("traceparent");
        return Optional.of(new Message(json.writeValueAsString(new PostCreated(post.get("post_id").s(), post.get("author_id").s())),
                trace == null ? null : trace.s()));
    }
}
