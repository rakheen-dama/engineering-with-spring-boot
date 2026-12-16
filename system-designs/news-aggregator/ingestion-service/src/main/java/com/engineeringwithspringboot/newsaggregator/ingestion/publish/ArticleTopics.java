package com.engineeringwithspringboot.newsaggregator.ingestion.publish;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topic this service owns. Keyed by article id, so one article's versions stay in order in one partition;
 * compacted, so the last version of every article stays readable and a new consumer can rebuild its copy.
 */
@Configuration
public class ArticleTopics {

    private final String articles;

    ArticleTopics(@Value("${ingestion.topic}") String articles) {
        this.articles = articles;
    }

    public String articles() {
        return articles;
    }

    @Bean
    NewTopic newsArticles() {
        return TopicBuilder.name(articles).partitions(3).replicas(1)
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT).build();
    }
}
