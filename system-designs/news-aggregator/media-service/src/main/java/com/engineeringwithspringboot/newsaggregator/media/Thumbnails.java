package com.engineeringwithspringboot.newsaggregator.media;

import com.engineeringwithspringboot.newsaggregator.media.images.ImageFetcher;
import com.engineeringwithspringboot.newsaggregator.media.images.ImageUnavailable;
import com.engineeringwithspringboot.newsaggregator.media.images.Thumbnailer;
import com.engineeringwithspringboot.newsaggregator.media.publish.ThumbnailTopics;
import com.engineeringwithspringboot.newsaggregator.media.store.ThumbnailStore;
import com.engineeringwithspringboot.newsaggregator.media.trace.TraceContexts;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns an article's image into thumbnails: fetch, resize, store, record. The record and the
 * {@code news.thumbnails} event are written in one transaction (outbox).
 */
@Component
public class Thumbnails {

    private static final Logger log = LoggerFactory.getLogger(Thumbnails.class);

    /** What {@code news.thumbnails} carries (spec: {@code contracts/events/thumbnail.schema.json}). */
    record ThumbnailEvent(UUID articleId, int articleVersion, String imageUrl, Map<String, String> thumbnails) {
    }

    private final ImageFetcher fetcher;
    private final Thumbnailer thumbnailer;
    private final ThumbnailStore store;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final ThumbnailTopics topics;
    private final TraceContexts traces;
    private final JsonMapper json;

    Thumbnails(ImageFetcher fetcher, Thumbnailer thumbnailer, ThumbnailStore store, JdbcClient jdbc,
               TransactionTemplate transactions, ThumbnailTopics topics, TraceContexts traces, JsonMapper json) {
        this.fetcher = fetcher;
        this.thumbnailer = thumbnailer;
        this.store = store;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.topics = topics;
        this.traces = traces;
        this.json = json;
    }

    /** Whether this image of this article was already handled (done or given up on). */
    public boolean handled(UUID articleId, String imageUrl) {
        return jdbc.sql("SELECT count(*) FROM images WHERE article_id = :id AND image_url = :url")
                .param("id", articleId).param("url", imageUrl).query(Integer.class).single() > 0;
    }

    /**
     * Makes and stores the thumbnails of one image. {@code announce}: send them on {@code news.thumbnails} (the
     * async path); the inline ❌ path returns them to ingestion-service instead. An image that can't be had is
     * recorded as failed ({@link ImageUnavailable}); any other failure (storage, the database) is left to the caller
     * to retry.
     */
    public Map<String, String> make(UUID articleId, int articleVersion, String imageUrl, boolean announce) {
        byte[] original;
        Map<String, byte[]> sizes;
        try {
            original = fetcher.fetch(imageUrl);
            sizes = thumbnailer.render(original);
        } catch (ImageUnavailable e) {
            log.info("no thumbnails for {} ({}): {}", articleId, imageUrl, e.getMessage());
            record(articleId, articleVersion, imageUrl, "FAILED", null, null, e.getMessage());
            throw e;
        }
        var hash = sha256(original);
        var urls = new LinkedHashMap<>(store.save(articleId, hash, sizes));
        transactions.executeWithoutResult(tx -> {
            record(articleId, articleVersion, imageUrl, "DONE", hash, urls, null);
            if (announce) {
                var event = new ThumbnailEvent(articleId, articleVersion, imageUrl, urls);
                jdbc.sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (:t, :k, :p, :trace)")
                        .param("t", topics.thumbnails()).param("k", articleId.toString())
                        .param("p", json.writeValueAsString(event)).param("trace", traces.current())
                        .update();
            }
        });
        return urls;
    }

    private void record(UUID articleId, int version, String imageUrl, String status, String hash,
                        Map<String, String> urls, String error) {
        jdbc.sql("""
                INSERT INTO images (article_id, image_url, article_version, status, content_hash, thumbnails,
                                    attempts, error)
                VALUES (:id, :url, :version, :status, :hash, :thumbs::jsonb, 1, :error)
                ON CONFLICT (article_id, image_url) DO UPDATE SET status = excluded.status,
                    content_hash = excluded.content_hash, thumbnails = excluded.thumbnails,
                    attempts = images.attempts + 1, error = excluded.error, updated_at = now()""")
                .param("id", articleId).param("url", imageUrl).param("version", version).param("status", status)
                .param("hash", hash).param("thumbs", urls == null ? null : json.writeValueAsString(urls))
                .param("error", error)
                .update();
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
