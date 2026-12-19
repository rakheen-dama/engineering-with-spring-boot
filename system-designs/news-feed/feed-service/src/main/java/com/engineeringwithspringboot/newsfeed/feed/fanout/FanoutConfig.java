package com.engineeringwithspringboot.newsfeed.feed.fanout;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.Role;
import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.aws.Outbound;
import com.engineeringwithspringboot.newsfeed.feed.trace.TraceContexts;
import java.util.function.Consumer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;

/** The workers: each queue has its own threads, so the chunks of a large fan-out never keep a new post waiting. */
@Configuration
class FanoutConfig {

    private final SqsClient sqs;
    private final TraceContexts traces;
    private final JsonMapper json;
    private final FeedProperties properties;

    FanoutConfig(SqsClient sqs, TraceContexts traces, JsonMapper json, FeedProperties properties) {
        this.sqs = sqs;
        this.traces = traces;
        this.json = json;
        this.properties = properties;
    }

    @Bean
    @ConditionalOnMissingBean
    FeedHooks feedHooks() {
        return new FeedHooks() { };
    }

    @Bean
    ChunkQueue chunkQueue() {
        var queue = new Outbound(sqs, properties.queues().chunks());
        return chunk -> queue.send(json.writeValueAsString(chunk), traces.current());
    }

    @Bean
    QueueListener newPosts(Queues queues, Fanout fanout) {
        return listener("new-post", queues.fanout, body -> fanout.newPost(json.readValue(body, PostRef.class)));
    }

    @Bean
    QueueListener chunks(Queues queues, Fanout fanout) {
        return listener("fanout-chunk", queues.chunks, body -> fanout.copy(json.readValue(body, Fanout.Chunk.class)));
    }

    @Bean
    QueueListener newFollows(Queues queues, Backfill backfill) {
        return listener("new-follow", queues.follows,
                body -> backfill.followed(json.readValue(body, Backfill.Followed.class)));
    }

    /** With the {@code api} role alone, a listener has no threads. */
    private QueueListener listener(String name, String queueUrl, Consumer<String> handler) {
        int threads = properties.roles().contains(Role.WORKER) ? properties.queues().threads() : 0;
        return new QueueListener(sqs, traces, name, queueUrl, threads, properties.queues().longPoll(), handler);
    }
}
