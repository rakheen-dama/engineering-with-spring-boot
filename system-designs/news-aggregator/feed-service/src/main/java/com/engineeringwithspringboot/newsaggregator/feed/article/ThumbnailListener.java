package com.engineeringwithspringboot.newsaggregator.feed.article;

import com.engineeringwithspringboot.newsaggregator.feed.cache.CacheWriter;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Applies {@code news.thumbnails}. The two topics are read independently, so thumbnails can arrive before the
 * article version they were made for: then the record is retried until it has arrived. Thumbnails for an image the
 * article no longer has are dropped.
 */
@Component
class ThumbnailListener {

    private final ReadModel readModel;
    private final CacheWriter cache;
    private final JsonMapper json;

    ThumbnailListener(ReadModel readModel, CacheWriter cache, JsonMapper json) {
        this.readModel = readModel;
        this.cache = cache;
        this.json = json;
    }

    @KafkaListener(topics = "${feed.topics.thumbnails}", groupId = "${feed.group}", concurrency = "3")
    void on(String payload) {
        var event = json.readValue(payload, ThumbnailEvent.class);
        switch (readModel.applyThumbnails(event)) {
            case APPLIED -> readModel.find(event.articleId()).ifPresent(cache::changed);
            case ARTICLE_NOT_YET_HERE -> throw new IllegalStateException(
                    "thumbnails for " + event.articleId() + " v" + event.articleVersion() + " came first; retrying");
            case STALE -> { }
        }
    }
}
