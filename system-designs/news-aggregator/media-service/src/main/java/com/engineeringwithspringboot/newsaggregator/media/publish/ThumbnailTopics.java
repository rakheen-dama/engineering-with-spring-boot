package com.engineeringwithspringboot.newsaggregator.media.publish;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** The topic this service owns. Keyed by article id, like {@code news.articles}. */
@Configuration
public class ThumbnailTopics {

    private final String thumbnails;

    ThumbnailTopics(@Value("${media.topics.thumbnails}") String thumbnails) {
        this.thumbnails = thumbnails;
    }

    public String thumbnails() {
        return thumbnails;
    }

    @Bean
    NewTopic newsThumbnails() {
        return TopicBuilder.name(thumbnails).partitions(3).replicas(1).build();
    }
}
