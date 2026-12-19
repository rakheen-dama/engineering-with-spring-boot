package com.engineeringwithspringboot.newsfeed.posts.publish;

import com.engineeringwithspringboot.newsfeed.posts.Post;
import com.engineeringwithspringboot.newsfeed.posts.PostsProperties;
import com.engineeringwithspringboot.newsfeed.posts.aws.Outbound;
import com.engineeringwithspringboot.newsfeed.posts.stream.StreamRelay;
import com.engineeringwithspringboot.newsfeed.posts.trace.TraceContexts;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class PublishConfig {

    @Bean
    @ConditionalOnMissingBean
    PublishHook publishHook() {
        return postId -> { };
    }

    @Bean
    FanoutQueue fanoutQueue(SqsClient sqs, PostsProperties properties, JsonMapper json, TraceContexts traces) {
        return new FanoutQueue(new Outbound(sqs, properties.fanoutQueue()), json, traces);
    }

    @Bean
    Publisher publisher(PostsProperties properties, FanoutQueue queue, PublishHook hook, RestClient.Builder http) {
        return switch (properties.publish()) {
            case INLINE -> new InlinePublisher(http.baseUrl(properties.feedUrl().toString())
                    .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(HttpClientSettings.defaults()
                            .withTimeouts(Duration.ofSeconds(2), properties.feedTimeout()))).build());
            case AFTER_SAVE -> new AfterSavePublisher(queue, hook);
            case STREAM -> new StreamPublisher(hook);
        };
    }

    @Bean
    @ConditionalOnProperty(name = "posts.publish", havingValue = "stream")
    StreamRelay relay(DynamoDbClient dynamoDb, DynamoDbStreamsClient streams, PostsProperties properties,
                      FanoutQueue queue, TraceContexts traces) {
        return new StreamRelay(dynamoDb, streams, "posts", properties.relayInterval(), item -> {
            var trace = item.containsKey("traceparent") ? item.get("traceparent").s() : null;
            traces.continueTrace(trace, "relay post", () ->
                    queue.send(new Post.Ref(item.get("post_id").s(), item.get("author_id").s())));
        });
    }
}
