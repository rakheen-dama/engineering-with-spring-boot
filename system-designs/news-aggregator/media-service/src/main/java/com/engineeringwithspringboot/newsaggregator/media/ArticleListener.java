package com.engineeringwithspringboot.newsaggregator.media;

import com.engineeringwithspringboot.newsaggregator.media.images.ImageUnavailable;
import java.util.Map;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The async path (episode 7): every article version with an image this service hasn't handled yet gets thumbnails.
 * An image that can't be had (fetched after the fetcher's attempts, or read) is recorded as failed and skipped: the
 * article keeps its placeholder, and the partition moves on. Any other failure (object storage, the database) is
 * retried in place ({@link ListenerConfig}).
 */
@Component
class ArticleListener {

    /** The fields of {@code news.articles} this service needs; the rest is ignored. */
    record Article(UUID id, int version, String imageUrl, Map<String, String> thumbnails) {
    }

    private final Thumbnails thumbnails;
    private final JsonMapper json;

    ArticleListener(Thumbnails thumbnails, JsonMapper json) {
        this.thumbnails = thumbnails;
        this.json = json;
    }

    @KafkaListener(topics = "${media.topics.articles}", groupId = "${media.group}", concurrency = "3")
    void on(String payload) {
        var article = json.readValue(payload, Article.class);
        if (article.imageUrl() == null || article.thumbnails() != null
                || thumbnails.handled(article.id(), article.imageUrl())) {
            return;     // no image, made inline already (episode 7's ❌ option), or done before
        }
        try {
            thumbnails.make(article.id(), article.version(), article.imageUrl(), true);
        } catch (ImageUnavailable e) {
            // recorded as FAILED by make(); final for this image
        }
    }
}
