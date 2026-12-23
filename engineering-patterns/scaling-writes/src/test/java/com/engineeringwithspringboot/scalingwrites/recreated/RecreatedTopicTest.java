package com.engineeringwithspringboot.scalingwrites.recreated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.EngagementContractSupport;
import com.engineeringwithspringboot.scalingwrites.Race;
import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import com.engineeringwithspringboot.scalingwrites.kafka.TopicsReady;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

/**
 * The batch consumer keeps its Kafka offsets in Postgres. If the topic is deleted and created
 * again (a wiped dev broker, a topic recreated by hand), those offsets belong to the old topic:
 * the new one starts again at 0. A writer that trusted them would skip every new event as
 * "already applied" until the new offsets caught up, silently losing acknowledged likes.
 */
class RecreatedTopicTest extends EngagementContractSupport {

    @Autowired
    Admin admin;

    @Autowired
    TopicsReady topicsReady;

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @Override
    protected String strategyKey() {
        return "hot-split";   // any strategy behind the batch consumer; this one has its own topic
    }

    @Test
    void likesOnARecreatedTopicAreCounted_notSkippedByOffsetsFromTheOldOne() throws Exception {
        long post = createPosts(1).getFirst();
        like(post, 200);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(strategy().likes(post)).as("likes before the topic is recreated").isEqualTo(200));

        // As if the app stopped, the broker was wiped, and the app started again. (The consumer is
        // stopped first: while it is subscribed, the broker would auto-create the topic it asks for.)
        var writer = listeners.getListenerContainer("batch-writer");
        writer.stop();
        try {
            recreate(Topics.HOT_SPLIT);
        } finally {
            writer.start();   // other tests share this context, and with it the writer
        }

        like(post, 50);
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(strategy().likes(post)).as("likes after the topic is recreated").isEqualTo(250));
    }

    private void like(long post, int times) throws Exception {
        var outcomes = Race.run(times, _ -> strategy().like(post));
        assertThat(Race.failures(outcomes)).as("likes rejected").isZero();
    }

    private void recreate(String topic) throws Exception {
        admin.deleteTopics(List.of(topic)).all().get();
        await().atMost(Duration.ofSeconds(30))
                .until(() -> !admin.listTopics().names().get().contains(topic));
        var created = List.of(new NewTopic(topic, 8, (short) 1));
        // Deletion finishes in the background: retry until the name is free.
        await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> {
            admin.createTopics(created).all().get();
            return true;
        });
        assertThat(topicsReady.await(created)).as("the new topic's leaders are serving").isTrue();
    }
}
