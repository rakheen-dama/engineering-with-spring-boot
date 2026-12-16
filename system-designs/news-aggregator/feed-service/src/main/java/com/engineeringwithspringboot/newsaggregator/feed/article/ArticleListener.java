package com.engineeringwithspringboot.newsaggregator.feed.article;

import com.engineeringwithspringboot.newsaggregator.feed.cache.CacheWriter;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Applies {@code news.articles} to the read model, then writes the article as the read model now has it to the
 * cache. Offsets are committed after both. The cache write happens even when this version was applied before: if
 * Redis failed after Postgres committed, the retried record finds the read model already current, and the cache
 * must still get it (the cache keeps the newest {@code rev}, so writing again is harmless).
 */
@Component
class ArticleListener {

    private final ReadModel readModel;
    private final CacheWriter cache;
    private final JsonMapper json;

    ArticleListener(ReadModel readModel, CacheWriter cache, JsonMapper json) {
        this.readModel = readModel;
        this.cache = cache;
        this.json = json;
    }

    @KafkaListener(topics = "${feed.topics.articles}", groupId = "${feed.group}", concurrency = "3")
    void on(String payload) {
        var event = json.readValue(payload, ArticleEvent.class);
        readModel.apply(event).or(() -> readModel.find(event.id())).ifPresent(cache::changed);
    }
}
